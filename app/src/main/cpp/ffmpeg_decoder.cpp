#include <jni.h>
#include <android/log.h>
#include <cstdlib>
#include <new>
#include <android/native_window.h>
#include <android/native_window_jni.h>

extern "C" {
#include <libavutil/mem.h>
#include <libavcodec/avcodec.h>
#include <libavcodec/mediacodec.h>
#include <libavcodec/jni.h>
#include <libavformat/avformat.h>
#include <libavutil/dict.h>
#include <libavutil/error.h>
#include <libavutil/time.h>
#include <libswscale/swscale.h>
}
#include <pthread.h>
#include <unistd.h>
#include <atomic>
#include <algorithm>
#include <chrono>
#include <cmath>
#include <condition_variable>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <mutex>
#include <string>

namespace {
JavaVM* gJavaVm = nullptr;
constexpr int64_t kMaxFrozenNs = 250000000;

struct ClockSnapshot {
    bool valid = false;
    int64_t positionUs = 0;
    int64_t monotonicNs = 0;
    double masterSpeed = 1.0;
    bool playing = false;
    int64_t clipStartUs = 0;
    int64_t sourceOffsetUs = 0;
    double clipSpeed = 1.0;
    int64_t generation = -1;
};

struct DecoderSession {
    std::string source;
    jobject surface = nullptr;
    int width = 1280;
    int height = 720;

    std::mutex mutex;
    std::condition_variable condition;
    pthread_t worker{};
    bool workerStarted = false;
    std::atomic<bool> stop{false};

    int state = 0; // 0=starting, 1=ready, -1=failed, 2=released
    std::string error;

    bool playing = false;
    // Wait for the owning player to provide the initial source position. Rendering an
    // implicit frame-zero step here can flash the original clip's opening frame before
    // a split segment's source offset arrives from the master clock.
    bool stepPending = false;
    bool seekPending = false;
    int64_t seekTargetUs = 0;
    uint64_t seekGeneration = 0;
    float manualSpeed = 1.0f;
    int64_t localPositionUs = 0;
    int64_t localAnchorNs = 0;
    ClockSnapshot clock;
    int64_t lastRenderedPtsUs = -1;
    int64_t lastPresentNs = 0;
    uint64_t traceFrameCount = 0;

    AVFormatContext* format = nullptr;
    AVCodecContext* codec = nullptr;
    AVMediaCodecContext* mediaCodec = nullptr;
    ANativeWindow* outputWindow = nullptr;
    SwsContext* sws = nullptr;
    int windowWidth = 0;
    int windowHeight = 0;
    bool hardwareDecoder = false;
    std::string decoderName;
    AVPacket* packet = nullptr;
    AVFrame* frame = nullptr;
    int videoStream = -1;
    AVRational timeBase{1, AV_TIME_BASE};
    int64_t streamStart = 0;
};

static int64_t monotonicNs() {
    return std::chrono::duration_cast<std::chrono::nanoseconds>(
        std::chrono::steady_clock::now().time_since_epoch()).count();
}

static int interruptInput(void* opaque) {
    auto* session = static_cast<DecoderSession*>(opaque);
    return session && session->stop.load() ? 1 : 0;
}

static std::string ffmpegError(int code) {
    char buffer[AV_ERROR_MAX_STRING_SIZE] = {};
    av_strerror(code, buffer, sizeof(buffer));
    return std::string(buffer);
}

static void setError(DecoderSession* session, const std::string& message) {
    std::lock_guard<std::mutex> lock(session->mutex);
    session->error = message;
    session->state = -1;
    session->condition.notify_all();
}

static int64_t expectedSourceUsLocked(const DecoderSession* session, int64_t nowNs) {
    if (session->clock.valid) {
        const auto& c = session->clock;
        const int64_t elapsedUs = c.playing
            ? static_cast<int64_t>(std::max<int64_t>(0, nowNs - c.monotonicNs) / 1000.0 * c.masterSpeed)
            : 0;
        const int64_t timelineUs = std::max<int64_t>(0, c.positionUs + elapsedUs);
        const int64_t clipElapsedUs = std::max<int64_t>(0, timelineUs - c.clipStartUs);
        return std::max<int64_t>(0, c.sourceOffsetUs +
            static_cast<int64_t>(clipElapsedUs * c.clipSpeed));
    }
    const int64_t elapsedUs = session->playing
        ? static_cast<int64_t>(std::max<int64_t>(0, nowNs - session->localAnchorNs) / 1000.0 *
            session->manualSpeed)
        : 0;
    return std::max<int64_t>(0, session->localPositionUs + elapsedUs);
}

static const char* mediaCodecDecoderName(AVCodecID id) {
    switch (id) {
        case AV_CODEC_ID_H264: return "h264_mediacodec";
        case AV_CODEC_ID_HEVC: return "hevc_mediacodec";
        case AV_CODEC_ID_MPEG2VIDEO: return "mpeg2_mediacodec";
        case AV_CODEC_ID_MPEG4: return "mpeg4_mediacodec";
        case AV_CODEC_ID_VP8: return "vp8_mediacodec";
        case AV_CODEC_ID_VP9: return "vp9_mediacodec";
        case AV_CODEC_ID_AV1: return "av1_mediacodec";
        default: return nullptr;
    }
}

static const char* softwareDecoderName(AVCodecID id) {
    switch (id) {
        case AV_CODEC_ID_H264: return "h264";
        case AV_CODEC_ID_HEVC: return "hevc";
        case AV_CODEC_ID_MPEG2VIDEO: return "mpeg2video";
        case AV_CODEC_ID_MPEG4: return "mpeg4";
        case AV_CODEC_ID_VP8: return "vp8";
        case AV_CODEC_ID_VP9: return "vp9";
        case AV_CODEC_ID_AV1: return "av1";
        default: return nullptr;
    }
}

static void closeDecoder(DecoderSession* session) {
    if (session->codec) {
        // Release FFmpeg's caller-owned surface reference before freeing the
        // codec context; the decoder keeps its own reference until close.
        if (session->mediaCodec) {
            if (session->codec->hwaccel_context) av_mediacodec_default_free(session->codec);
            else av_free(session->mediaCodec);
            session->mediaCodec = nullptr;
        }
        avcodec_free_context(&session->codec);
    }
    av_packet_free(&session->packet);
    av_frame_free(&session->frame);
}

static bool openCodec(DecoderSession* session, const AVCodec* decoder, bool hardware,
                      std::string* failure) {
    session->codec = avcodec_alloc_context3(decoder);
    if (!session->codec) {
        if (failure) *failure = "FFmpeg could not allocate a video decoder";
        return false;
    }
    AVStream* stream = session->format->streams[session->videoStream];
    int result = avcodec_parameters_to_context(session->codec, stream->codecpar);
    if (result < 0) {
        if (failure) *failure = "FFmpeg could not read codec parameters: " + ffmpegError(result);
        avcodec_free_context(&session->codec);
        return false;
    }
    session->codec->pkt_timebase = stream->time_base;
    session->codec->thread_count = 1;
    session->codec->thread_type = 0;
    if (!hardware) {
        // Software decode is the usual cause of choppy 1080p playback. Frame and
        // slice threading use the spare cores; presentation is clock-paced, so the
        // extra frame latency is invisible.
        const long cores = sysconf(_SC_NPROCESSORS_ONLN);
        session->codec->thread_count = static_cast<int>(std::clamp<long>(cores - 1, 1, 4));
        session->codec->thread_type = FF_THREAD_FRAME | FF_THREAD_SLICE;
        session->codec->flags2 |= AV_CODEC_FLAG2_FAST;
    }

    if (hardware) {
        session->mediaCodec = av_mediacodec_alloc_context();
        if (!session->mediaCodec) {
            if (failure) *failure = "FFmpeg MediaCodec support was not included in this build";
            avcodec_free_context(&session->codec);
            return false;
        }
        result = av_mediacodec_default_init(session->codec, session->mediaCodec, session->surface);
        if (result < 0) {
            if (session->codec->hwaccel_context) av_mediacodec_default_free(session->codec);
            else av_free(session->mediaCodec);
            session->mediaCodec = nullptr;
            if (failure) *failure = "FFmpeg could not attach MediaCodec to the preview surface: " +
                ffmpegError(result);
            avcodec_free_context(&session->codec);
            return false;
        }
    }

    result = avcodec_open2(session->codec, decoder, nullptr);
    if (result < 0) {
        if (session->mediaCodec) {
            if (session->codec->hwaccel_context) av_mediacodec_default_free(session->codec);
            else av_free(session->mediaCodec);
            session->mediaCodec = nullptr;
        }
        if (failure) *failure = "FFmpeg could not open decoder " +
            std::string(decoder->name ? decoder->name : "unknown") + ": " + ffmpegError(result);
        avcodec_free_context(&session->codec);
        return false;
    }
    session->hardwareDecoder = hardware;
    session->decoderName = decoder->name ? decoder->name : "unknown";
    return true;
}

static bool openDecoder(DecoderSession* session, JNIEnv* env) {
    session->format = avformat_alloc_context();
    if (!session->format) {
        setError(session, "FFmpeg could not allocate a media container");
        return false;
    }
    session->format->interrupt_callback.callback = interruptInput;
    session->format->interrupt_callback.opaque = session;

    AVDictionary* openOptions = nullptr;
    av_dict_set(&openOptions, "probesize", "2000000", 0);
    av_dict_set(&openOptions, "analyzeduration", "500000", 0);
    int result = avformat_open_input(&session->format, session->source.c_str(), nullptr, &openOptions);
    av_dict_free(&openOptions);
    if (result < 0) {
        setError(session, "FFmpeg could not open the video: " + ffmpegError(result));
        return false;
    }
    for (unsigned int i = 0; i < session->format->nb_streams; ++i) {
        const AVMediaType type = session->format->streams[i]->codecpar->codec_type;
        if (type == AVMEDIA_TYPE_AUDIO || type == AVMEDIA_TYPE_SUBTITLE ||
            type == AVMEDIA_TYPE_DATA || type == AVMEDIA_TYPE_ATTACHMENT) {
            session->format->streams[i]->discard = AVDISCARD_ALL;
        }
    }
    result = avformat_find_stream_info(session->format, nullptr);
    if (result < 0) {
        setError(session, "FFmpeg could not read video stream information: " + ffmpegError(result));
        return false;
    }

    const AVCodec* streamCodec = nullptr;
    result = av_find_best_stream(session->format, AVMEDIA_TYPE_VIDEO, -1, -1, &streamCodec, 0);
    if (result < 0 || !streamCodec) {
        setError(session, "The selected media does not contain a supported video stream");
        return false;
    }
    session->videoStream = result;
    AVStream* stream = session->format->streams[session->videoStream];
    session->timeBase = stream->time_base;
    session->streamStart = stream->start_time == AV_NOPTS_VALUE ? 0 : stream->start_time;

    std::string hardwareFailure;
    const char* hardwareName = mediaCodecDecoderName(stream->codecpar->codec_id);
    const AVCodec* hardwareDecoder = hardwareName ? avcodec_find_decoder_by_name(hardwareName) : nullptr;
    if (!hardwareName) hardwareFailure = "No MediaCodec decoder is registered for this codec.";
    else if (!hardwareDecoder) hardwareFailure = std::string("FFmpeg build does not contain ") + hardwareName + ".";

    const bool opened = hardwareDecoder && openCodec(session, hardwareDecoder, true, &hardwareFailure);
    if (!opened) {
        if (session->codec || session->packet || session->frame) closeDecoder(session);
        const char* softwareName = softwareDecoderName(stream->codecpar->codec_id);
        const AVCodec* softwareDecoder = softwareName
            ? avcodec_find_decoder_by_name(softwareName)
            : avcodec_find_decoder(stream->codecpar->codec_id);
        std::string softwareFailure;
        if (!softwareDecoder || !openCodec(session, softwareDecoder, false, &softwareFailure)) {
            setError(session, "FFmpeg could not open a hardware or software decoder. " +
                hardwareFailure + " " + softwareFailure);
            return false;
        }
        session->outputWindow = ANativeWindow_fromSurface(env, session->surface);
        if (!session->outputWindow) {
            setError(session, "FFmpeg software decoder could not access the preview SurfaceTexture");
            return false;
        }
        __android_log_print(ANDROID_LOG_WARN, "KineticFFmpeg",
            "Using FFmpeg software decoder %s after MediaCodec was unavailable: %s",
            softwareDecoder->name ? softwareDecoder->name : "unknown",
            hardwareFailure.c_str());
    }

    session->packet = av_packet_alloc();
    session->frame = av_frame_alloc();
    if (!session->packet || !session->frame) {
        setError(session, "FFmpeg could not allocate video frame buffers");
        return false;
    }

    {
        std::lock_guard<std::mutex> lock(session->mutex);
        session->state = 1;
        session->error.clear();
        session->condition.notify_all();
    }
    __android_log_print(ANDROID_LOG_INFO, "KineticFFmpeg",
        "Direct FFmpeg decoder ready: mode=%s codec=%s size=%dx%d",
        session->hardwareDecoder ? "MediaCodec" : "software",
        session->decoderName.c_str(),
        session->codec->width, session->codec->height);
    return true;
}

static int64_t frameSourceTimeUs(const DecoderSession* session, const AVFrame* frame) {
    int64_t pts = frame->best_effort_timestamp;
    if (pts == AV_NOPTS_VALUE) pts = frame->pts;
    if (pts == AV_NOPTS_VALUE) return -1;
    return av_rescale_q(pts - session->streamStart, session->timeBase, AV_TIME_BASE_Q);
}

static bool renderHardwareFrame(DecoderSession* session, AVFrame* frame) {
    auto* buffer = reinterpret_cast<AVMediaCodecBuffer*>(frame->data[3]);
    if (!buffer) return false;

    bool playing = false;
    bool stepPending = false;
    bool seekPending = false;
    int64_t seekTargetUs = 0;
    int64_t ptsUs = frameSourceTimeUs(session, frame);
    int64_t expectedUs = 0;
    double rate = 1.0;
    {
        std::lock_guard<std::mutex> lock(session->mutex);
        playing = session->playing;
        stepPending = session->stepPending;
        seekPending = session->seekPending;
        seekTargetUs = session->seekTargetUs;
        expectedUs = expectedSourceUsLocked(session, monotonicNs());
        // The master transport and clip can each run up to 4x. The
        // source clock advances at their product, so preserve the full
        // combined range when converting source-time deltas to wall time.
        rate = session->clock.valid
            ? std::clamp(session->clock.masterSpeed * session->clock.clipSpeed, 0.01, 16.0)
            : std::clamp(static_cast<double>(session->manualSpeed), 0.1, 4.0);
    }
    if (ptsUs < 0) ptsUs = expectedUs;
    if (seekPending) {
        av_mediacodec_release_buffer(buffer, 0);
        return true;
    }

    if (!playing) {
        if (!stepPending) {
            av_mediacodec_release_buffer(buffer, 0);
            return true;
        }
        const int64_t target = seekTargetUs;
        if (ptsUs + 40000 < target) {
            av_mediacodec_release_buffer(buffer, 0);
            return true;
        }
        const int result = av_mediacodec_release_buffer(buffer, 1);
        if (result < 0) return false;
        std::lock_guard<std::mutex> lock(session->mutex);
        session->lastRenderedPtsUs = ptsUs;
        session->stepPending = false;
        session->condition.notify_all();
        return true;
    }

    int64_t deltaUs = ptsUs - expectedUs;
    if (deltaUs < -100000 && monotonicNs() - session->lastPresentNs < kMaxFrozenNs) {
        av_mediacodec_release_buffer(buffer, 0);
        return true;
    }

    // Keep MediaCodec's output queue bounded. Very early frames wait until
    // they are close enough to the presentation clock for timed release.
    while (deltaUs > 500000 && !session->stop.load()) {
        std::unique_lock<std::mutex> lock(session->mutex);
        session->condition.wait_for(lock, std::chrono::milliseconds(8));
        if (session->seekPending) {
            lock.unlock();
            av_mediacodec_release_buffer(buffer, 0);
            return true;
        }
        if (!session->playing) {
            const bool stepNow = session->stepPending;
            const int64_t pausedTargetUs = session->seekTargetUs;
            lock.unlock();
            if (!stepNow || ptsUs + 40000 < pausedTargetUs) {
                av_mediacodec_release_buffer(buffer, 0);
                return true;
            }
            const int pausedResult = av_mediacodec_release_buffer(buffer, 1);
            if (pausedResult < 0) return false;
            std::lock_guard<std::mutex> pausedLock(session->mutex);
            session->lastRenderedPtsUs = ptsUs;
            session->stepPending = false;
            session->condition.notify_all();
            return true;
        }
        expectedUs = expectedSourceUsLocked(session, monotonicNs());
        deltaUs = ptsUs - expectedUs;
    }
    if (session->stop.load()) {
        av_mediacodec_release_buffer(buffer, 0);
        return true;
    }

    const int64_t now = monotonicNs();
    const int64_t renderAt = now + static_cast<int64_t>(
        std::max<int64_t>(0, deltaUs) * 1000.0 / rate);
    int result = av_mediacodec_render_buffer_at_time(buffer, renderAt);
    if (result < 0) result = av_mediacodec_release_buffer(buffer, 1);
    if (result < 0) return false;

    session->lastPresentNs = monotonicNs();
    std::lock_guard<std::mutex> lock(session->mutex);
    session->lastRenderedPtsUs = ptsUs;
    return true;
}


static bool renderSoftwareFrame(DecoderSession* session, AVFrame* frame) {
    if (!session->outputWindow) return false;
    int64_t ptsUs = frameSourceTimeUs(session, frame);
    bool shouldRender = false;
    bool pausedFrame = false;

    while (!session->stop.load()) {
        std::unique_lock<std::mutex> lock(session->mutex);
        if (session->seekPending) return true;
        const bool playing = session->playing;
        const bool step = session->stepPending;
        const int64_t targetUs = session->seekTargetUs;
        const int64_t expectedUs = expectedSourceUsLocked(session, monotonicNs());
        if (ptsUs < 0) ptsUs = expectedUs;

        if (!playing) {
            if (!step || ptsUs + 40000 < targetUs) return true;
            shouldRender = true;
            pausedFrame = true;
            break;
        }

        const int64_t deltaUs = ptsUs - expectedUs;
        if (deltaUs < -100000 && monotonicNs() - session->lastPresentNs < kMaxFrozenNs) return true;
        if (deltaUs <= 2000) {
            // Present close to the master clock instead of showing frames
            // noticeably early and letting the next decoded frames bunch up.
            shouldRender = true;
            break;
        }
        const double playbackRate = session->clock.valid
            ? std::clamp(session->clock.masterSpeed * session->clock.clipSpeed, 0.01, 16.0)
            : std::clamp(static_cast<double>(session->manualSpeed), 0.1, 4.0);
        const int64_t waitUs = static_cast<int64_t>(deltaUs / playbackRate);
        session->condition.wait_for(lock,
            std::chrono::microseconds(std::clamp<int64_t>(waitUs, 500, 8000)));
    }

    if (!shouldRender || session->stop.load()) return true;

    // Convert to a preview-sized buffer instead of the full source resolution:
    // 1080p+ sources cost ~2x the colour conversion and memory bandwidth for no
    // visible gain on a phone-sized preview.
    const int longEdge = std::max(frame->width, frame->height);
    const double previewScale = longEdge > 1280 ? 1280.0 / longEdge : 1.0;
    const int targetWidth = std::max(2, static_cast<int>(frame->width * previewScale) & ~1);
    const int targetHeight = std::max(2, static_cast<int>(frame->height * previewScale) & ~1);
    if (session->windowWidth != targetWidth || session->windowHeight != targetHeight) {
        const int geometryResult = ANativeWindow_setBuffersGeometry(
            session->outputWindow, targetWidth, targetHeight, WINDOW_FORMAT_RGBA_8888);
        if (geometryResult < 0) return false;
        session->windowWidth = targetWidth;
        session->windowHeight = targetHeight;
    }

    ANativeWindow_Buffer buffer{};
    if (ANativeWindow_lock(session->outputWindow, &buffer, nullptr) != 0) return false;

    session->sws = sws_getCachedContext(
        session->sws,
        frame->width,
        frame->height,
        static_cast<AVPixelFormat>(frame->format),
        buffer.width,
        buffer.height,
        AV_PIX_FMT_RGBA,
        SWS_FAST_BILINEAR,
        nullptr,
        nullptr,
        nullptr
    );
    if (!session->sws) {
        ANativeWindow_unlockAndPost(session->outputWindow);
        return false;
    }

    uint8_t* destination[4] = {
        static_cast<uint8_t*>(buffer.bits), nullptr, nullptr, nullptr
    };
    int destinationLinesize[4] = {buffer.stride * 4, 0, 0, 0};
    const int rows = sws_scale(
        session->sws,
        frame->data,
        frame->linesize,
        0,
        frame->height,
        destination,
        destinationLinesize
    );
    const int postResult = ANativeWindow_unlockAndPost(session->outputWindow);
    if (rows <= 0 || postResult != 0) return false;
    session->lastPresentNs = monotonicNs();

    {
        std::lock_guard<std::mutex> lock(session->mutex);
        session->lastRenderedPtsUs = ptsUs;
        if (pausedFrame) session->stepPending = false;
        session->condition.notify_all();
    }
    return true;
}

static bool renderFrame(DecoderSession* session, AVFrame* frame) {
    // Trace the actual decoded timestamps before presentation. This separates
    // demux/decode timestamp failures from SurfaceTexture/GLES presentation bugs.
    const int64_t ptsUs = frameSourceTimeUs(session, frame);
    int64_t expectedUs = 0;
    bool playing = false;
    bool seekPending = false;
    bool stepPending = false;
    {
        std::lock_guard<std::mutex> lock(session->mutex);
        expectedUs = expectedSourceUsLocked(session, monotonicNs());
        playing = session->playing;
        seekPending = session->seekPending;
        stepPending = session->stepPending;
    }
    const uint64_t frameNumber = ++session->traceFrameCount;
    if (frameNumber <= 8 || frameNumber % 30 == 0) {
        __android_log_print(ANDROID_LOG_INFO, "KineticFrameTrace",
            "decoded=%llu decoder=%s hw=%d source=%s ptsUs=%lld expectedUs=%lld deltaUs=%lld playing=%d seek=%d step=%d streamStart=%lld tb=%d/%d",
            static_cast<unsigned long long>(frameNumber),
            session->decoderName.c_str(), session->hardwareDecoder ? 1 : 0,
            session->source.c_str(), static_cast<long long>(ptsUs),
            static_cast<long long>(expectedUs),
            static_cast<long long>(ptsUs >= 0 ? ptsUs - expectedUs : 0),
            playing ? 1 : 0, seekPending ? 1 : 0, stepPending ? 1 : 0,
            static_cast<long long>(session->streamStart),
            session->timeBase.num, session->timeBase.den);
    }
    return session->hardwareDecoder
        ? renderHardwareFrame(session, frame)
        : renderSoftwareFrame(session, frame);
}

static bool applyPendingSeek(DecoderSession* session) {
    int64_t targetUs = 0;
    uint64_t generation = 0;
    {
        std::lock_guard<std::mutex> lock(session->mutex);
        if (!session->seekPending) return true;
        targetUs = session->seekTargetUs;
        generation = session->seekGeneration;
        // Keep seekPending set while the demuxer seeks. A newer request may
        // arrive concurrently and must not be cleared by this older seek.
    }

    AVStream* stream = session->format->streams[session->videoStream];
    const int64_t targetTs = session->streamStart +
        av_rescale_q(targetUs, AV_TIME_BASE_Q, stream->time_base);
    const int result = av_seek_frame(session->format, session->videoStream,
        targetTs, AVSEEK_FLAG_BACKWARD);
    if (result < 0) {
        setError(session, "FFmpeg could not seek to the requested frame: " + ffmpegError(result));
        return false;
    }
    avcodec_flush_buffers(session->codec);
    if (!session->hardwareDecoder) session->codec->skip_frame = AVDISCARD_NONREF;
    {
        std::lock_guard<std::mutex> lock(session->mutex);
        if (session->seekGeneration == generation) {
            session->lastPresentNs = monotonicNs();
            session->seekPending = false;
        }
        session->condition.notify_all();
    }
    return true;
}

static bool drainDecoder(DecoderSession* session, bool* received) {
    while (!session->stop.load()) {
        const int result = avcodec_receive_frame(session->codec, session->frame);
        if (result == AVERROR(EAGAIN) || result == AVERROR_EOF) return true;
        if (result < 0) {
            setError(session, "FFmpeg video decoding failed: " + ffmpegError(result));
            return false;
        }
        *received = true;
        if (!session->hardwareDecoder && session->codec->skip_frame != AVDISCARD_DEFAULT) {
            const int64_t catchUpPts = frameSourceTimeUs(session, session->frame);
            int64_t catchUpExpected = 0;
            {
                std::lock_guard<std::mutex> lock(session->mutex);
                catchUpExpected = expectedSourceUsLocked(session, monotonicNs());
            }
            if (catchUpPts < 0 || catchUpPts >= catchUpExpected - 250000) {
                session->codec->skip_frame = AVDISCARD_DEFAULT;
            }
        }
        const bool rendered = renderFrame(session, session->frame);
        av_frame_unref(session->frame);
        if (!rendered) {
            setError(session, "FFmpeg could not present a decoded frame to the preview surface");
            return false;
        }
    }
    return true;
}

static void cleanupSession(DecoderSession* session) {
    closeDecoder(session);
    if (session->format) avformat_close_input(&session->format);
    if (session->sws) {
        sws_freeContext(session->sws);
        session->sws = nullptr;
    }
    if (session->outputWindow) {
        ANativeWindow_release(session->outputWindow);
        session->outputWindow = nullptr;
    }
}

static void* decoderThread(void* opaque) {
    auto* session = static_cast<DecoderSession*>(opaque);
    JNIEnv* env = nullptr;
    if (!gJavaVm || gJavaVm->AttachCurrentThread(&env, nullptr) != JNI_OK) {
        setError(session, "FFmpeg decoder thread could not attach to the Android runtime");
        return nullptr;
    }

    av_log_set_level(AV_LOG_WARNING);
    avformat_network_init();
    if (!openDecoder(session, env)) {
        cleanupSession(session);
        gJavaVm->DetachCurrentThread();
        return nullptr;
    }

    bool eof = false;
    while (!session->stop.load()) {
        bool hadPendingSeek = false;
        {
            std::lock_guard<std::mutex> lock(session->mutex);
            hadPendingSeek = session->seekPending;
        }
        if (!applyPendingSeek(session)) break;
        if (hadPendingSeek) eof = false;

        // A newer seek can arrive while av_seek_frame is running. Do not read
        // or submit packets from the older seek position.
        {
            std::lock_guard<std::mutex> lock(session->mutex);
            if (session->seekPending) continue;
        }

        bool shouldRead = false;
        {
            std::unique_lock<std::mutex> lock(session->mutex);
            if (!session->playing && !session->stepPending) {
                session->condition.wait_for(lock, std::chrono::milliseconds(25), [&] {
                    return session->stop.load() || session->playing ||
                        session->stepPending || session->seekPending;
                });
            }
            if (session->stop.load()) break;
            shouldRead = session->playing || session->stepPending;
        }
        if (!shouldRead) continue;

        if (eof) {
            std::lock_guard<std::mutex> lock(session->mutex);
            session->playing = false;
            session->stepPending = false;
            session->condition.notify_all();
            continue;
        }

        const int readResult = av_read_frame(session->format, session->packet);
        if (readResult == AVERROR_EOF) {
            eof = true;
            int flushResult = avcodec_send_packet(session->codec, nullptr);
            if (flushResult == AVERROR(EAGAIN)) {
                // The decoder still has output queued. Drain it before retrying
                // the null packet; ignoring EAGAIN here can lose delayed B-frames.
                bool received = false;
                if (!drainDecoder(session, &received)) break;
                flushResult = avcodec_send_packet(session->codec, nullptr);
            }
            if (flushResult < 0 && flushResult != AVERROR_EOF) {
                setError(session, "FFmpeg could not flush delayed video frames: " +
                    ffmpegError(flushResult));
                break;
            }
            bool received = false;
            if (!drainDecoder(session, &received)) break;
            continue;
        }
        if (readResult < 0) {
            if (session->stop.load()) break;
            setError(session, "FFmpeg could not read the next video packet: " + ffmpegError(readResult));
            break;
        }

        // Discard a packet if scrubbing requested a newer position while the
        // demuxer was reading it. The next loop iteration applies that seek.
        {
            std::lock_guard<std::mutex> lock(session->mutex);
            if (session->seekPending) {
                av_packet_unref(session->packet);
                continue;
            }
        }

        if (session->packet->stream_index == session->videoStream) {
            int sendResult = avcodec_send_packet(session->codec, session->packet);
            if (sendResult == AVERROR(EAGAIN)) {
                bool received = false;
                if (!drainDecoder(session, &received)) {
                    av_packet_unref(session->packet);
                    break;
                }
                sendResult = avcodec_send_packet(session->codec, session->packet);
            }
            if (sendResult < 0 && sendResult != AVERROR_EOF) {
                av_packet_unref(session->packet);
                setError(session, "FFmpeg rejected a video packet: " + ffmpegError(sendResult));
                break;
            }
            bool received = false;
            if (!drainDecoder(session, &received)) {
                av_packet_unref(session->packet);
                break;
            }
        }
        av_packet_unref(session->packet);
    }

    cleanupSession(session);
    {
        std::lock_guard<std::mutex> lock(session->mutex);
        if (session->state != -1) session->state = session->stop.load() ? 2 : 1;
        session->condition.notify_all();
    }
    gJavaVm->DetachCurrentThread();
    return nullptr;
}

static DecoderSession* fromHandle(jlong handle) {
    return reinterpret_cast<DecoderSession*>(static_cast<intptr_t>(handle));
}
} // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    gJavaVm = vm;
    av_jni_set_java_vm(vm, nullptr);
    return JNI_VERSION_1_6;
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_kinetic_app_engine_NativeFfmpegDecoder_nativeCreate(
    JNIEnv* env, jobject, jstring sourcePath, jobject surface, jint width, jint height) {
    if (!sourcePath || !surface || !gJavaVm) return 0;
    const char* chars = env->GetStringUTFChars(sourcePath, nullptr);
    if (!chars) return 0;

    auto* session = new (std::nothrow) DecoderSession();
    if (!session) {
        env->ReleaseStringUTFChars(sourcePath, chars);
        return 0;
    }
    session->source = chars;
    env->ReleaseStringUTFChars(sourcePath, chars);
    session->surface = env->NewGlobalRef(surface);
    session->width = std::max(16, static_cast<int>(width));
    session->height = std::max(16, static_cast<int>(height));
    if (!session->surface) {
        delete session;
        return 0;
    }
    session->localAnchorNs = monotonicNs();

    if (pthread_create(&session->worker, nullptr, decoderThread, session) != 0) {
        env->DeleteGlobalRef(session->surface);
        delete session;
        return 0;
    }
    session->workerStarted = true;
    return static_cast<jlong>(reinterpret_cast<intptr_t>(session));
}

extern "C" JNIEXPORT void JNICALL
Java_com_kinetic_app_engine_NativeFfmpegDecoder_nativeSetClock(
    JNIEnv*, jobject, jlong handle, jlong positionUs, jlong monotonicNsValue,
    jdouble masterSpeed, jboolean playing, jlong clipStartUs, jlong sourceOffsetUs,
    jdouble clipSpeed, jlong generation) {
    auto* session = fromHandle(handle);
    if (!session || session->stop.load()) return;
    std::lock_guard<std::mutex> lock(session->mutex);
    const int64_t now = monotonicNs();
    ClockSnapshot next;
    next.valid = true;
    next.positionUs = std::max<jlong>(0, positionUs);
    next.monotonicNs = monotonicNsValue > 0 ? monotonicNsValue : now;
    next.masterSpeed = std::clamp(static_cast<double>(masterSpeed), 0.1, 4.0);
    next.playing = playing == JNI_TRUE;
    next.clipStartUs = clipStartUs;
    next.sourceOffsetUs = std::max<jlong>(0, sourceOffsetUs);
    next.clipSpeed = std::clamp(static_cast<double>(clipSpeed), 0.1, 4.0);
    next.generation = generation;

    // Callers fold the segment identity and source-mapping revision into
    // generation. Do not compare clipStart/sourceOffset here: the GPU path
    // deliberately re-anchors those values on every heartbeat to integrate
    // animated speed curves without seeking on every frame.
    const bool mappingChanged = !session->clock.valid ||
        session->clock.generation != generation;
    if (mappingChanged) {
        const int64_t elapsedUs = next.playing
            ? static_cast<int64_t>(std::max<int64_t>(0, now - next.monotonicNs) / 1000.0 * next.masterSpeed)
            : 0;
        const int64_t timelineUs = std::max<int64_t>(0, next.positionUs + elapsedUs);
        const int64_t target = std::max<int64_t>(0, next.sourceOffsetUs +
            static_cast<int64_t>(std::max<int64_t>(0, timelineUs - next.clipStartUs) * next.clipSpeed));
        session->seekTargetUs = target;
        session->seekPending = true;
        ++session->seekGeneration;
        session->stepPending = !next.playing;
    }
    session->clock = next;
    session->playing = next.playing;
    if (next.playing) session->stepPending = false;
    session->condition.notify_all();
}

extern "C" JNIEXPORT void JNICALL
Java_com_kinetic_app_engine_NativeFfmpegDecoder_nativeSeek(
    JNIEnv*, jobject, jlong handle, jlong targetUs) {
    auto* session = fromHandle(handle);
    if (!session || session->stop.load()) return;
    std::lock_guard<std::mutex> lock(session->mutex);
    const int64_t now = monotonicNs();
    session->seekTargetUs = std::max<jlong>(0, targetUs);
    session->seekPending = true;
    ++session->seekGeneration;
    session->stepPending = !session->playing;
    session->localPositionUs = session->seekTargetUs;
    session->localAnchorNs = now;

    // A direct seek changes the source-time origin. If a master clock was
    // already active, rebase it too; otherwise frame pacing continues against
    // the pre-seek position and can discard or mis-time the requested frames.
    if (session->clock.valid) {
        session->clock.positionUs = 0;
        session->clock.monotonicNs = now;
        session->clock.clipStartUs = 0;
        session->clock.sourceOffsetUs = session->seekTargetUs;
    }
    session->condition.notify_all();
}

extern "C" JNIEXPORT void JNICALL
Java_com_kinetic_app_engine_NativeFfmpegDecoder_nativeSetSpeed(
    JNIEnv*, jobject, jlong handle, jfloat speed) {
    auto* session = fromHandle(handle);
    if (!session || session->stop.load()) return;
    std::lock_guard<std::mutex> lock(session->mutex);
    session->localPositionUs = expectedSourceUsLocked(session, monotonicNs());
    session->localAnchorNs = monotonicNs();
    session->manualSpeed = std::clamp(static_cast<float>(speed), 0.1f, 4.0f);
    session->condition.notify_all();
}

extern "C" JNIEXPORT void JNICALL
Java_com_kinetic_app_engine_NativeFfmpegDecoder_nativePlay(
    JNIEnv*, jobject, jlong handle) {
    auto* session = fromHandle(handle);
    if (!session || session->stop.load()) return;
    std::lock_guard<std::mutex> lock(session->mutex);
    const int64_t now = monotonicNs();
    session->localPositionUs = expectedSourceUsLocked(session, now);
    session->localAnchorNs = now;
    session->playing = true;
    session->stepPending = false;
    if (session->clock.valid) {
        session->clock.monotonicNs = now;
        session->clock.playing = true;
    }
    session->condition.notify_all();
}

extern "C" JNIEXPORT void JNICALL
Java_com_kinetic_app_engine_NativeFfmpegDecoder_nativePause(
    JNIEnv*, jobject, jlong handle) {
    auto* session = fromHandle(handle);
    if (!session || session->stop.load()) return;
    std::lock_guard<std::mutex> lock(session->mutex);
    const int64_t now = monotonicNs();
    session->localPositionUs = expectedSourceUsLocked(session, now);
    session->localAnchorNs = now;
    session->playing = false;
    // Keep a pending paused seek's single-frame request alive until it is drawn.
    if (session->clock.valid) {
        if (session->clock.playing) {
            const int64_t elapsedUs = static_cast<int64_t>(
                std::max<int64_t>(0, now - session->clock.monotonicNs) / 1000.0 *
                session->clock.masterSpeed);
            session->clock.positionUs += elapsedUs;
        }
        session->clock.monotonicNs = now;
        session->clock.playing = false;
    }
    session->condition.notify_all();
}

extern "C" JNIEXPORT jint JNICALL
Java_com_kinetic_app_engine_NativeFfmpegDecoder_nativeState(
    JNIEnv*, jobject, jlong handle) {
    auto* session = fromHandle(handle);
    if (!session) return -1;
    std::lock_guard<std::mutex> lock(session->mutex);
    return session->state;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_kinetic_app_engine_NativeFfmpegDecoder_nativeError(
    JNIEnv* env, jobject, jlong handle) {
    auto* session = fromHandle(handle);
    if (!session) return env->NewStringUTF("FFmpeg decoder is not initialized");
    std::lock_guard<std::mutex> lock(session->mutex);
    return env->NewStringUTF(session->error.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_kinetic_app_engine_NativeFfmpegDecoder_nativeRelease(
    JNIEnv* env, jobject, jlong handle) {
    auto* session = fromHandle(handle);
    if (!session) return;
    session->stop.store(true);
    session->condition.notify_all();
    if (session->workerStarted && !pthread_equal(pthread_self(), session->worker)) {
        pthread_join(session->worker, nullptr);
    }
    if (session->surface) env->DeleteGlobalRef(session->surface);
    session->state = 2;
    delete session;
}
