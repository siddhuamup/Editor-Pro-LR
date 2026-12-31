#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <fstream>
#include <vector>

#ifdef USE_LIBRAW
#include "libraw/libraw.h"
#endif

#define LOG_TAG "CleanLR_Raw16"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)

namespace {

// Fast IEEE-754 float32 -> float16 (half-float) converter for Android Bitmap.Config.RGBA_F16
inline uint16_t floatToHalf(float value) {
    uint32_t bits = 0;
    std::memcpy(&bits, &value, sizeof(bits));
    uint32_t sign = (bits >> 16) & 0x8000u;
    int32_t exp = static_cast<int32_t>((bits >> 23) & 0xFFu) - 127 + 15;
    uint32_t mant = bits & 0x007FFFFFu;

    if (exp <= 0) {
        if (exp < -10) return static_cast<uint16_t>(sign);
        mant |= 0x00800000u;
        uint32_t shifted = mant >> (14 - exp);
        return static_cast<uint16_t>(sign | shifted);
    } else if (exp >= 31) {
        return static_cast<uint16_t>(sign | 0x7C00u);
    }
    return static_cast<uint16_t>(sign | (static_cast<uint32_t>(exp) << 10) | (mant >> 13));
}

inline float srgbEncode(float lin) {
    float c = std::clamp(lin, 0.0f, 1.5f);
    if (c <= 0.0031308f) return c * 12.92f;
    return 1.055f * std::pow(c, 1.0f / 2.4f) - 0.055f;
}

inline int bayerColorAt(int x, int y, int cfaPattern) {
    // Returns 0=R, 1=G(on R row), 2=G(on B row), 3=B
    // cfaPattern: 0=RGGB, 1=GRBG, 2=GBRG, 3=BGGR
    int rx = x & 1;
    int ry = y & 1;
    switch (cfaPattern) {
        case 0: // RGGB
            if (ry == 0) return rx == 0 ? 0 : 1;
            return rx == 0 ? 2 : 3;
        case 1: // GRBG
            if (ry == 0) return rx == 0 ? 1 : 0;
            return rx == 0 ? 3 : 2;
        case 2: // GBRG
            if (ry == 0) return rx == 0 ? 2 : 3;
            return rx == 0 ? 0 : 1;
        default: // BGGR
            if (ry == 0) return rx == 0 ? 3 : 2;
            return rx == 0 ? 1 : 0;
    }
}

/**
 * High-precision 5x5 Malvar-He-Cutler (2004) Linear 16-bit Bayer Demosaic
 * + White Balance + 3x3 Color Correction Matrix -> RGBA_F16 output.
 */
void demosaicMalvar16ToHalf(
    const uint16_t* bayer,
    int width,
    int height,
    int cfaPattern,
    float blackLevel,
    float whiteLevel,
    const float wb[3],
    const float ccm[9],
    uint16_t* outHalfRgba
) {
    const float invRange = 1.0f / std::max(whiteLevel - blackLevel, 1.0f);
    const uint16_t oneHalf = floatToHalf(1.0f);

    auto sample = [&](int x, int y) -> float {
        int cx = std::clamp(x, 0, width - 1);
        int cy = std::clamp(y, 0, height - 1);
        float v = (static_cast<float>(bayer[cy * width + cx]) - blackLevel) * invRange;
        return std::max(0.0f, v);
    };

    for (int y = 0; y < height; ++y) {
        for (int x = 0; x < width; ++x) {
            const float c0 = sample(x, y);
            const int color = bayerColorAt(x, y, cfaPattern);

            float r = 0.0f, g = 0.0f, b = 0.0f;

            if (color == 0 || color == 3) {
                // R or B location:
                const float gN = sample(x, y - 1);
                const float gS = sample(x, y + 1);
                const float gW = sample(x - 1, y);
                const float gE = sample(x + 1, y);
                const float cN2 = sample(x, y - 2);
                const float cS2 = sample(x, y + 2);
                const float cW2 = sample(x - 2, y);
                const float cE2 = sample(x + 2, y);

                const float gInterp = (2.0f * (gN + gS + gW + gE) + 4.0f * c0 - (cN2 + cS2 + cW2 + cE2)) * 0.125f;

                const float dNW = sample(x - 1, y - 1);
                const float dNE = sample(x + 1, y - 1);
                const float dSW = sample(x - 1, y + 1);
                const float dSE = sample(x + 1, y + 1);
                const float oppInterp = (2.0f * (dNW + dNE + dSW + dSE) + 6.0f * c0 - 1.5f * (cN2 + cS2 + cW2 + cE2)) * 0.125f;

                if (color == 0) {
                    r = c0;
                    g = gInterp;
                    b = oppInterp;
                } else {
                    r = oppInterp;
                    g = gInterp;
                    b = c0;
                }
            } else {
                // G location (1 = G on R row, 2 = G on B row):
                const float hW = sample(x - 1, y);
                const float hE = sample(x + 1, y);
                const float vN = sample(x, y - 1);
                const float vS = sample(x, y + 1);
                const float gN2 = sample(x, y - 2);
                const float gS2 = sample(x, y + 2);
                const float gW2 = sample(x - 2, y);
                const float gE2 = sample(x + 2, y);
                const float dNW = sample(x - 1, y - 1);
                const float dNE = sample(x + 1, y - 1);
                const float dSW = sample(x - 1, y + 1);
                const float dSE = sample(x + 1, y + 1);

                const float horiz = (4.0f * (hW + hE) + 5.0f * c0 - (gW2 + gE2 + dNW + dNE + dSW + dSE) + 0.5f * (gN2 + gS2)) * 0.125f;
                const float vert  = (4.0f * (vN + vS) + 5.0f * c0 - (gN2 + gS2 + dNW + dNE + dSW + dSE) + 0.5f * (gW2 + gE2)) * 0.125f;

                g = c0;
                if (color == 1) {
                    r = horiz;
                    b = vert;
                } else {
                    r = vert;
                    b = horiz;
                }
            }

            // Apply White Balance gains
            r = std::max(0.0f, r) * wb[0];
            g = std::max(0.0f, g) * wb[1];
            b = std::max(0.0f, b) * wb[2];

            // Apply 3x3 Color Correction Matrix (Camera RGB -> Linear Display P3 / sRGB)
            float cr = ccm[0] * r + ccm[1] * g + ccm[2] * b;
            float cg = ccm[3] * r + ccm[4] * g + ccm[5] * b;
            float cb = ccm[6] * r + ccm[7] * g + ccm[8] * b;

            // Gentle highlight roll-off + sRGB/P3 transfer encoding in 16-bit half-float
            cr = srgbEncode(cr);
            cg = srgbEncode(cg);
            cb = srgbEncode(cb);

            const size_t outIdx = static_cast<size_t>(y * width + x) * 4;
            outHalfRgba[outIdx + 0] = floatToHalf(cr);
            outHalfRgba[outIdx + 1] = floatToHalf(cg);
            outHalfRgba[outIdx + 2] = floatToHalf(cb);
            outHalfRgba[outIdx + 3] = oneHalf;
        }
    }
}

} // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_cleanlr_raw_NativeRawDemosaic_nativeIsLibRawEnabled(JNIEnv*, jobject) {
#ifdef USE_LIBRAW
    return JNI_TRUE;
#else
    return JNI_FALSE;
#endif
}

JNIEXPORT jboolean JNICALL
Java_com_cleanlr_raw_NativeRawDemosaic_nativeDemosaicBayer16ToRgbaF16(
    JNIEnv* env,
    jobject,
    jshortArray bayer16Arr,
    jint width,
    jint height,
    jint cfaPattern,
    jfloat blackLevel,
    jfloat whiteLevel,
    jfloatArray wbGainsArr,
    jfloatArray ccmArr,
    jshortArray outRgbaF16Arr
) {
    if (!bayer16Arr || !wbGainsArr || !ccmArr || !outRgbaF16Arr || width <= 2 || height <= 2) {
        return JNI_FALSE;
    }
    const jsize expectedIn = width * height;
    const jsize expectedOut = width * height * 4;
    if (env->GetArrayLength(bayer16Arr) < expectedIn || env->GetArrayLength(outRgbaF16Arr) < expectedOut) {
        return JNI_FALSE;
    }

    jshort* inPtr = env->GetShortArrayElements(bayer16Arr, nullptr);
    jfloat* wbPtr = env->GetFloatArrayElements(wbGainsArr, nullptr);
    jfloat* ccmPtr = env->GetFloatArrayElements(ccmArr, nullptr);
    jshort* outPtr = env->GetShortArrayElements(outRgbaF16Arr, nullptr);

    if (!inPtr || !wbPtr || !ccmPtr || !outPtr) {
        if (inPtr) env->ReleaseShortArrayElements(bayer16Arr, inPtr, JNI_ABORT);
        if (wbPtr) env->ReleaseFloatArrayElements(wbGainsArr, wbPtr, JNI_ABORT);
        if (ccmPtr) env->ReleaseFloatArrayElements(ccmArr, ccmPtr, JNI_ABORT);
        if (outPtr) env->ReleaseShortArrayElements(outRgbaF16Arr, outPtr, JNI_ABORT);
        return JNI_FALSE;
    }

    float wb[3] = { wbPtr[0], wbPtr[1], wbPtr[2] };
    float ccm[9];
    std::memcpy(ccm, ccmPtr, sizeof(ccm));

    demosaicMalvar16ToHalf(
        reinterpret_cast<const uint16_t*>(inPtr),
        width,
        height,
        cfaPattern,
        blackLevel,
        whiteLevel,
        wb,
        ccm,
        reinterpret_cast<uint16_t*>(outPtr)
    );

    env->ReleaseShortArrayElements(bayer16Arr, inPtr, JNI_ABORT);
    env->ReleaseFloatArrayElements(wbGainsArr, wbPtr, JNI_ABORT);
    env->ReleaseFloatArrayElements(ccmArr, ccmPtr, JNI_ABORT);
    env->ReleaseShortArrayElements(outRgbaF16Arr, outPtr, 0);
    return JNI_TRUE;
}

JNIEXPORT jshortArray JNICALL
Java_com_cleanlr_raw_NativeRawDemosaic_nativeDecodeRawFileToRgbaF16(
    JNIEnv* env,
    jobject,
    jstring filePathStr,
    jint maxEdgePx,
    jintArray outDimsArr
) {
    if (!filePathStr || !outDimsArr || env->GetArrayLength(outDimsArr) < 2) return nullptr;
    const char* path = env->GetStringUTFChars(filePathStr, nullptr);
    if (!path) return nullptr;

#ifdef USE_LIBRAW
    LibRaw processor;
    processor.imgdata.params.output_bps = 16;
    processor.imgdata.params.use_camera_wb = 1;
    processor.imgdata.params.no_auto_bright = 0;
    processor.imgdata.params.output_color = 1; // sRGB / P3 linear-compatible
    processor.imgdata.params.user_qual = 3;    // AHD demosaic
    processor.imgdata.params.half_size = (maxEdgePx > 0 && maxEdgePx <= 2400) ? 1 : 0;

    int ret = processor.open_file(path);
    env->ReleaseStringUTFChars(filePathStr, path);
    if (ret != LIBRAW_SUCCESS) return nullptr;

    ret = processor.unpack();
    if (ret != LIBRAW_SUCCESS) {
        processor.recycle();
        return nullptr;
    }
    ret = processor.dcraw_process();
    if (ret != LIBRAW_SUCCESS) {
        processor.recycle();
        return nullptr;
    }

    int errc = 0;
    libraw_processed_image_t* img = processor.dcraw_make_mem_image(&errc);
    if (!img || img->type != LIBRAW_IMAGE_BITMAP || img->bits != 16 || img->colors < 3) {
        if (img) LibRaw::dcraw_clear_mem(img);
        processor.recycle();
        return nullptr;
    }

    const int w = img->width;
    const int h = img->height;
    const int totalPx = w * h;
    jshortArray result = env->NewShortArray(totalPx * 4);
    if (!result) {
        LibRaw::dcraw_clear_mem(img);
        processor.recycle();
        return nullptr;
    }

    std::vector<uint16_t> halfBuf(static_cast<size_t>(totalPx) * 4);
    const uint16_t* src16 = reinterpret_cast<const uint16_t*>(img->data);
    const uint16_t oneHalf = floatToHalf(1.0f);
    const float inv65535 = 1.0f / 65535.0f;
    for (int i = 0; i < totalPx; ++i) {
        halfBuf[i * 4 + 0] = floatToHalf(static_cast<float>(src16[i * 3 + 0]) * inv65535);
        halfBuf[i * 4 + 1] = floatToHalf(static_cast<float>(src16[i * 3 + 1]) * inv65535);
        halfBuf[i * 4 + 2] = floatToHalf(static_cast<float>(src16[i * 3 + 2]) * inv65535);
        halfBuf[i * 4 + 3] = oneHalf;
    }

    jint dims[2] = { w, h };
    env->SetIntArrayRegion(outDimsArr, 0, 2, dims);
    env->SetShortArrayRegion(result, 0, totalPx * 4, reinterpret_cast<const jshort*>(halfBuf.data()));
    LibRaw::dcraw_clear_mem(img);
    processor.recycle();
    LOGI("LibRaw 16-bit AHD decoded %dx%d -> RGBA_F16", w, h);
    return result;
#else
    env->ReleaseStringUTFChars(filePathStr, path);
    // Built-in native Bayer 16-bit demosaic is available via nativeDemosaicBayer16ToRgbaF16;
    // compressed DNG/ARW files fall back seamlessly to Android API 28+ Display P3 ImageDecoder.
    return nullptr;
#endif
}

} // extern "C"
