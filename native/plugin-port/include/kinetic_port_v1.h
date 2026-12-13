#pragma once
#include <cstdint>

/*
 * Kinetic Adobe Compatibility Port ABI v1
 * Header contract for Android-native ports. This is an interface specification,
 * not an Adobe SDK shim. Implementations must be built for Android ABIs.
 */
#define KINETIC_PORT_ABI_VERSION 1

#ifdef __cplusplus
extern "C" {
#endif

typedef struct KineticPortFrameV1 {
    uint32_t struct_size;
    uint32_t width;
    uint32_t height;
    uint32_t pixel_format; /* 1=RGBA8, 2=RGBA16F */
    uint32_t color_space;  /* 1=sRGB, 2=linear */
    double composition_time_seconds;
    double frame_rate;
    uint64_t frame_index;
    const void* input_pixels;
    void* output_pixels;
    uint64_t input_bytes;
    uint64_t output_bytes;
    const char* parameter_json; /* UTF-8 object of mapped numeric values */
    volatile uint32_t* cancel_flag;
} KineticPortFrameV1;

typedef struct KineticPortInfoV1 {
    uint32_t struct_size;
    uint32_t abi_version;
    const char* port_id;
    const char* port_version;
} KineticPortInfoV1;

/* Required exports:
 * int32_t kinetic_port_query_v1(KineticPortInfoV1* out_info);
 * int32_t kinetic_port_render_v1(const char* effect_match_name,
 *                                const KineticPortFrameV1* frame);
 * void kinetic_port_release_v1(void);
 *
 * Return 0 on success; nonzero values are port-defined errors.
 * The host owns frame buffers. A port must not retain their pointers after return.
 * A port must check cancel_flag during expensive work and return promptly.
 */

#ifdef __cplusplus
}
#endif
