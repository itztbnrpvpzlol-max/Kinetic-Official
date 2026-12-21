# Kinetic Cloud Rendering

The cloud worker deliberately launches Kinetic's own Android export engine in a headless Android Emulator. This preserves the app's Kotlin layer renderer, EffectStackRunner, audio mixer and MediaCodec export path instead of approximating projects with FFmpeg filters.

## Runtime

- One Android x86_64 API 35 emulator processes one render job at a time.
- The existing `render_jobs` PostgreSQL table is the durable queue.
- `render-worker.js` claims jobs with `FOR UPDATE SKIP LOCKED`, pushes the owner's .kpkg into the emulator, launches `CloudRenderActivity`, reads progress and retrieves the MP4.
- The authenticated app endpoints expose status and download; the server never exposes the on-disk output path.
- The app's Export screen defaults to cloud rendering and automatically downloads the completed MP4 into Movies/Kinetic. The local renderer remains selectable.

## Important performance note

Android Emulator hardware acceleration on Linux requires KVM. If `/dev/kvm` is absent, the installer still configures software emulation so the feature can run, but renders will be substantially slower. Android's official documentation explicitly describes unaccelerated emulation as slow and notes the nested-VM limitation. For production throughput, the VPS host must expose KVM; 8 vCPUs alone do not guarantee that.

## Job limits

The worker intentionally runs one render at a time on the 12 GB host to avoid exhausting memory with concurrent 4K frame buffers. The PostgreSQL queue safely accepts multiple users; jobs wait rather than competing for RAM. Output files are stored below `CLOUD_STORAGE_DIR/renders/<user-id>/`.
