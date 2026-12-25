// Orange GBA — puente libretro propio (MIT) hacia el núcleo mGBA (MPL-2.0).
// El núcleo se carga con dlopen desde libmgba.so incluido en el APK.
#include <jni.h>
#include <stdio.h>
#include <dlfcn.h>
#include <stdlib.h>
#include <string.h>
#include <stdio.h>
#include <stdint.h>
#include <stdbool.h>
#include <pthread.h>

// ---- Tipos libretro mínimos (API pública) ----
struct retro_game_info { const char* path; const void* data; size_t size; const char* meta; };
struct retro_system_info { const char* library_name; const char* library_version; const char* valid_extensions; bool need_fullpath; bool block_extract; };
struct retro_game_geometry { unsigned base_width, base_height, max_width, max_height; float aspect_ratio; };
struct retro_system_timing { double fps; double sample_rate; };
struct retro_system_av_info { struct retro_game_geometry geometry; struct retro_system_timing timing; };
struct retro_variable { const char* key; const char* value; };

#define RETRO_ENVIRONMENT_SET_ROTATION 1
#define RETRO_ENVIRONMENT_GET_OVERSCAN 2
#define RETRO_ENVIRONMENT_GET_CAN_DUPE 3
#define RETRO_ENVIRONMENT_SET_MESSAGE 6
#define RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY 9
#define RETRO_ENVIRONMENT_SET_PIXEL_FORMAT 10
#define RETRO_ENVIRONMENT_SET_INPUT_DESCRIPTORS 11
#define RETRO_ENVIRONMENT_SET_KEYBOARD_CALLBACK 12
#define RETRO_ENVIRONMENT_SET_DISK_CONTROL_INTERFACE 13
#define RETRO_ENVIRONMENT_SET_HW_RENDER 14
#define RETRO_ENVIRONMENT_GET_VARIABLE 15
#define RETRO_ENVIRONMENT_SET_VARIABLES 16
#define RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE 17
#define RETRO_ENVIRONMENT_SET_SUPPORT_NO_GAME 18
#define RETRO_ENVIRONMENT_GET_LIBRETRO_PATH 19
#define RETRO_ENVIRONMENT_SET_FRAME_TIME_CALLBACK 21
#define RETRO_ENVIRONMENT_SET_AUDIO_CALLBACK 22
#define RETRO_ENVIRONMENT_GET_RUMBLE_INTERFACE 23
#define RETRO_ENVIRONMENT_GET_INPUT_DEVICE_CAPABILITIES 24
#define RETRO_ENVIRONMENT_GET_SENSOR_INTERFACE (25 | 0x10000)
#define RETRO_ENVIRONMENT_GET_CAMERA_INTERFACE (26 | 0x10000)
#define RETRO_ENVIRONMENT_GET_LOG_INTERFACE 27
#define RETRO_ENVIRONMENT_GET_PERF_INTERFACE 28
#define RETRO_ENVIRONMENT_GET_LOCATION_INTERFACE 29
#define RETRO_ENVIRONMENT_GET_CORE_ASSETS_DIRECTORY 30
#define RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY 31
#define RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO 32
#define RETRO_ENVIRONMENT_SET_PROC_ADDRESS_CALLBACK 33
#define RETRO_ENVIRONMENT_SET_SUBSYSTEM_INFO 34
#define RETRO_ENVIRONMENT_SET_CONTROLLER_INFO 35
#define RETRO_ENVIRONMENT_SET_MEMORY_MAPS 36
#define RETRO_ENVIRONMENT_SET_GEOMETRY 37
#define RETRO_ENVIRONMENT_GET_USERNAME 38
#define RETRO_ENVIRONMENT_GET_LANGUAGE 39
#define RETRO_ENVIRONMENT_GET_CURRENT_SOFTWARE_FRAMEBUFFER 40
#define RETRO_ENVIRONMENT_GET_HW_RENDER_INTERFACE 41
#define RETRO_ENVIRONMENT_SET_SUPPORT_ACHIEVEMENTS 42
#define RETRO_ENVIRONMENT_SET_HW_RENDER_CONTEXT_NEGOTIATION_INTERFACE 43
#define RETRO_ENVIRONMENT_SET_SERIALIZATION_QUIRKS 44
#define RETRO_ENVIRONMENT_SET_HW_SHARED_CONTEXT 45
#define RETRO_ENVIRONMENT_GET_VFS_INTERFACE 46
#define RETRO_ENVIRONMENT_GET_LED_INTERFACE 47
#define RETRO_ENVIRONMENT_GET_AUDIO_VIDEO_ENABLE 48
#define RETRO_ENVIRONMENT_GET_MIDI_INTERFACE 49
#define RETRO_ENVIRONMENT_GET_FASTFORWARDING 50
#define RETRO_ENVIRONMENT_GET_TARGET_REFRESH_RATE 51
#define RETRO_ENVIRONMENT_GET_INPUT_BITMASKS 52
#define RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION 53
#define RETRO_ENVIRONMENT_SET_CORE_OPTIONS 54
#define RETRO_ENVIRONMENT_SET_CORE_OPTIONS_INTL 55
#define RETRO_ENVIRONMENT_SET_CORE_OPTIONS_DISPLAY 56
#define RETRO_ENVIRONMENT_GET_PREFERRED_HW_RENDER 57
#define RETRO_ENVIRONMENT_GET_DISK_CONTROL_INTERFACE_VERSION 58
#define RETRO_ENVIRONMENT_SET_DISK_CONTROL_EXT_INTERFACE 59
#define RETRO_ENVIRONMENT_GET_MESSAGE_INTERFACE_VERSION 60
#define RETRO_ENVIRONMENT_SET_MESSAGE_EXT 61
#define RETRO_ENVIRONMENT_GET_INPUT_MAX_USERS 62
#define RETRO_ENVIRONMENT_SET_AUDIO_BUFFER_STATUS_CALLBACK 63
#define RETRO_ENVIRONMENT_SET_MINIMUM_AUDIO_LATENCY 64
#define RETRO_ENVIRONMENT_SET_FASTFORWARDING_OVERRIDE 65
#define RETRO_ENVIRONMENT_SET_CONTENT_INFO_OVERRIDE 66
#define RETRO_ENVIRONMENT_GET_GAME_INFO_EXT 67
#define RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2 68
#define RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2_INTL 69
#define RETRO_ENVIRONMENT_SET_CORE_OPTIONS_UPDATE_DISPLAY_CALLBACK 70
#define RETRO_ENVIRONMENT_SET_VARIABLE 71
#define RETRO_ENVIRONMENT_GET_THROTTLE_STATE 72
#define RETRO_MEMORY_SAVE_RAM 0
#define RETRO_MEMORY_SYSTEM_RAM 2

typedef bool (*retro_environment_t)(unsigned, void*);
typedef void (*retro_video_refresh_t)(const void*, unsigned, unsigned, size_t);
typedef void (*retro_audio_sample_t)(int16_t, int16_t);
typedef size_t (*retro_audio_sample_batch_t)(const int16_t*, size_t);
typedef void (*retro_input_poll_t)(void);
typedef int16_t (*retro_input_state_t)(unsigned, unsigned, unsigned, unsigned);

static void* core_handle = NULL;
static struct {
    void (*set_environment)(retro_environment_t);
    void (*set_video_refresh)(retro_video_refresh_t);
    void (*set_audio_sample)(retro_audio_sample_t);
    void (*set_audio_sample_batch)(retro_audio_sample_batch_t);
    void (*set_input_poll)(retro_input_poll_t);
    void (*set_input_state)(retro_input_state_t);
    void (*init)(void);
    void (*deinit)(void);
    void (*get_system_info)(struct retro_system_info*);
    void (*get_system_av_info)(struct retro_system_av_info*);
    void (*set_controller_port_device)(unsigned, unsigned);
    void (*reset)(void);
    void (*run)(void);
    size_t (*serialize_size)(void);
    bool (*serialize)(void*, size_t);
    bool (*unserialize)(const void*, size_t);
    bool (*load_game)(const struct retro_game_info*);
    void (*unload_game)(void);
    void* (*get_memory_data)(unsigned);
    size_t (*get_memory_size)(unsigned);
    void (*cheat_reset)(void);
    void (*cheat_set)(unsigned, bool, const char*);
} R;

#define MAX_W 256
#define MAX_H 224
static uint16_t framebuf[MAX_W * MAX_H];
static unsigned frame_w = MAX_W, frame_h = MAX_H;
static volatile int buttons[16];
static char system_dir[1024] = "";
static char save_dir[1024] = "";
static char gb_model[64] = "Autodetect";
// Opciones del núcleo fijadas desde Java (paleta GB, color, solar...).
#define MAX_CORE_OPTIONS 16
static char opt_keys[MAX_CORE_OPTIONS][64];
static char opt_values[MAX_CORE_OPTIONS][128];
static int opt_count = 0;
static volatile bool vars_updated = true;
// Sensores del teléfono (ids libretro: 0-2 acelerómetro, 3-5 giroscopio, 6 luz)
static volatile float sensor_values[7] = {0};
static volatile bool sensors_enabled = true;
static volatile float rumble_level = 0;
// Imagen del usuario como fuente Game Boy Camera
static uint32_t* camera_frame = NULL;
static unsigned camera_w = 0, camera_h = 0;
static bool camera_started = false;
typedef bool (*retro_set_sensor_state_t)(unsigned, int, unsigned);
typedef float (*retro_sensor_get_input_t)(unsigned, unsigned);
struct retro_sensor_interface { retro_set_sensor_state_t set_sensor_state; retro_sensor_get_input_t get_sensor_input; };
typedef bool (*retro_rumble_set_state_t)(unsigned, int, uint16_t);
struct retro_rumble_interface { retro_rumble_set_state_t set_rumble_state; };
typedef bool (*retro_camera_start_t)(void);
typedef void (*retro_camera_stop_t)(void);
typedef void (*retro_camera_frame_raw_t)(const uint32_t*, unsigned, unsigned, size_t);
struct retro_camera_callback {
    uint64_t caps; unsigned width; unsigned height;
    retro_camera_start_t start; retro_camera_stop_t stop;
    retro_camera_frame_raw_t frame_raw_framebuffer;
    void* frame_opengl_texture; void* initialized; void* deinitialized;
};
static retro_camera_frame_raw_t camera_core_frame = NULL;
static unsigned camera_req_w = 0, camera_req_h = 0;
static bool sensor_set_state(unsigned port, int action, unsigned rate) {
    (void)port; (void)rate;
    // Acciones pares = activar, impares = desactivar (libretro).
    return sensors_enabled && (action % 2 == 0);
}
static float sensor_get_input(unsigned port, unsigned id) {
    (void)port;
    if (!sensors_enabled || id > 6) return 0;
    return sensor_values[id];
}
static bool rumble_set_state(unsigned port, int effect, uint16_t strength) {
    (void)port; (void)effect;
    rumble_level = strength / 65535.0f;
    return true;
}
static bool camera_start(void) {
    camera_started = true;
    if (camera_core_frame && camera_frame && camera_w && camera_h)
        camera_core_frame(camera_frame, camera_w, camera_h, camera_w * sizeof(uint32_t));
    return true;
}
static void camera_stop(void) { camera_started = false; }

// Audio ring buffer (estéreo int16)
#define AUDIO_CAP (65536 * 2)
static int16_t audio_buf[AUDIO_CAP];
static volatile size_t audio_head = 0, audio_tail = 0;
static pthread_mutex_t audio_lock = PTHREAD_MUTEX_INITIALIZER;

static bool env_cb(unsigned cmd, void* data) {
    switch (cmd) {
        case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT: {
            unsigned fmt = *(unsigned*)data; // 2 = RGB565
            return fmt == 2;
        }
        case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY:
        case RETRO_ENVIRONMENT_GET_CORE_ASSETS_DIRECTORY:
            *(const char**)data = system_dir; return true;
        case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY:
            *(const char**)data = save_dir; return true;
        case RETRO_ENVIRONMENT_GET_VARIABLE: {
            struct retro_variable* var = (struct retro_variable*)data;
            // Consola elegida para juegos GB/GBC (opción propia del núcleo mGBA).
            if (var->key && strcmp(var->key, "mgba_gb_model") == 0) {
                var->value = gb_model; return true;
            }
            if (var->key) {
                for (int i = 0; i < opt_count; i++) {
                    if (strcmp(var->key, opt_keys[i]) == 0) {
                        var->value = opt_values[i]; return true;
                    }
                }
            }
            var->value = NULL; return false;
        }
        case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE:
            *(bool*)data = vars_updated; vars_updated = false; return true;
        case RETRO_ENVIRONMENT_GET_SENSOR_INTERFACE: {
            struct retro_sensor_interface* iface = (struct retro_sensor_interface*)data;
            iface->set_sensor_state = sensor_set_state;
            iface->get_sensor_input = sensor_get_input;
            return true;
        }
        case RETRO_ENVIRONMENT_GET_RUMBLE_INTERFACE: {
            struct retro_rumble_interface* iface = (struct retro_rumble_interface*)data;
            iface->set_rumble_state = rumble_set_state;
            return true;
        }
        case RETRO_ENVIRONMENT_GET_CAMERA_INTERFACE: {
            struct retro_camera_callback* cb = (struct retro_camera_callback*)data;
            camera_core_frame = cb->frame_raw_framebuffer;
            camera_req_w = cb->width; camera_req_h = cb->height;
            cb->start = camera_start;
            cb->stop = camera_stop;
            return true;
        }
        case RETRO_ENVIRONMENT_GET_CAN_DUPE:
            *(bool*)data = true; return true;
        case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION:
            *(unsigned*)data = 0; return true;
        case RETRO_ENVIRONMENT_GET_LANGUAGE:
            *(unsigned*)data = 0; return true;
        case RETRO_ENVIRONMENT_GET_INPUT_BITMASKS:
            return false;
        case RETRO_ENVIRONMENT_SET_SUPPORT_NO_GAME:
        case RETRO_ENVIRONMENT_SET_INPUT_DESCRIPTORS:
        case RETRO_ENVIRONMENT_SET_VARIABLES:
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS:
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_INTL:
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2:
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2_INTL:
        case RETRO_ENVIRONMENT_SET_GEOMETRY:
        case RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO:
        case RETRO_ENVIRONMENT_SET_CONTROLLER_INFO:
        case RETRO_ENVIRONMENT_SET_SERIALIZATION_QUIRKS:
        case RETRO_ENVIRONMENT_SET_MESSAGE:
        case RETRO_ENVIRONMENT_SET_ROTATION:
        case RETRO_ENVIRONMENT_SET_SUPPORT_ACHIEVEMENTS:
            return true;
        default:
            return false;
    }
}

static void video_cb(const void* data, unsigned width, unsigned height, size_t pitch) {
    if (!data || width == 0 || height == 0) return;
    if (width > MAX_W) width = MAX_W;
    if (height > MAX_H) height = MAX_H;
    frame_w = width; frame_h = height;
    const uint8_t* src = (const uint8_t*)data;
    for (unsigned y = 0; y < height; y++)
        memcpy(framebuf + y * MAX_W, src + y * pitch, width * 2);
}

#define AUDIO_MASK (AUDIO_CAP - 1)
static void audio_push(const int16_t* samples, size_t frames) {
    size_t count = frames * 2;
    pthread_mutex_lock(&audio_lock);
    size_t used = (audio_head - audio_tail) & AUDIO_MASK;
    size_t room = AUDIO_CAP - 1 - used;
    if (count > room) count = room; // lleno: descartar el exceso
    size_t first = AUDIO_CAP - audio_head;
    if (first > count) first = count;
    memcpy(audio_buf + audio_head, samples, first * sizeof(int16_t));
    if (count > first)
        memcpy(audio_buf, samples + first, (count - first) * sizeof(int16_t));
    audio_head = (audio_head + count) & AUDIO_MASK;
    pthread_mutex_unlock(&audio_lock);
}
static void audio_cb(int16_t l, int16_t r) { int16_t s[2] = {l, r}; audio_push(s, 1); }
static size_t audio_batch_cb(const int16_t* data, size_t frames) { audio_push(data, frames); return frames; }
static void input_poll_cb(void) {}
static int16_t input_state_cb(unsigned port, unsigned device, unsigned index, unsigned id) {
    (void)index;
    if (port != 0 || device != 1 || id >= 16) return 0; // RETRO_DEVICE_JOYPAD=1
    return buttons[id] ? 1 : 0;
}

#define SYM(name) do { R.name = dlsym(core_handle, "retro_" #name); if (!R.name) return JNI_FALSE; } while (0)

JNIEXPORT jboolean JNICALL
Java_com_zakponeck_orangegba_Native_loadCore(JNIEnv* env, jclass clazz, jstring corePath, jstring sysDir, jstring saveDir) {
    (void)clazz;
    const char* path = (*env)->GetStringUTFChars(env, corePath, NULL);
    const char* sd = (*env)->GetStringUTFChars(env, sysDir, NULL);
    const char* vd = (*env)->GetStringUTFChars(env, saveDir, NULL);
    if (!path || !sd || !vd) {
        if (path) (*env)->ReleaseStringUTFChars(env, corePath, path);
        if (sd) (*env)->ReleaseStringUTFChars(env, sysDir, sd);
        if (vd) (*env)->ReleaseStringUTFChars(env, saveDir, vd);
        return JNI_FALSE;
    }
    strncpy(system_dir, sd, sizeof(system_dir) - 1);
    system_dir[sizeof(system_dir) - 1] = '\0';
    strncpy(save_dir, vd, sizeof(save_dir) - 1);
    save_dir[sizeof(save_dir) - 1] = '\0';
    if (!core_handle) core_handle = dlopen(path, RTLD_NOW | RTLD_LOCAL);
    (*env)->ReleaseStringUTFChars(env, corePath, path);
    (*env)->ReleaseStringUTFChars(env, sysDir, sd);
    (*env)->ReleaseStringUTFChars(env, saveDir, vd);
    if (!core_handle) return JNI_FALSE;
    SYM(set_environment); SYM(set_video_refresh); SYM(set_audio_sample);
    SYM(set_audio_sample_batch); SYM(set_input_poll); SYM(set_input_state);
    SYM(init); SYM(deinit); SYM(get_system_info); SYM(get_system_av_info);
    SYM(set_controller_port_device); SYM(reset); SYM(run);
    SYM(serialize_size); SYM(serialize); SYM(unserialize);
    SYM(load_game); SYM(unload_game); SYM(get_memory_data); SYM(get_memory_size);
    R.cheat_reset = dlsym(core_handle, "retro_cheat_reset");
    R.cheat_set = dlsym(core_handle, "retro_cheat_set");
    R.set_environment(env_cb);
    R.set_video_refresh(video_cb);
    R.set_audio_sample(audio_cb);
    R.set_audio_sample_batch(audio_batch_cb);
    R.set_input_poll(input_poll_cb);
    R.set_input_state(input_state_cb);
    R.init();
    R.set_controller_port_device(0, 1);
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_zakponeck_orangegba_Native_setGbModel(JNIEnv* env, jclass clazz, jstring model) {
    (void)clazz;
    if (!model) return;
    const char* text = (*env)->GetStringUTFChars(env, model, NULL);
    if (text) {
        strncpy(gb_model, text, sizeof(gb_model) - 1);
        gb_model[sizeof(gb_model) - 1] = '\0';
        (*env)->ReleaseStringUTFChars(env, model, text);
    }
}

JNIEXPORT void JNICALL
Java_com_zakponeck_orangegba_Native_setCoreOption(JNIEnv* env, jclass clazz, jstring key, jstring value) {
    (void)clazz;
    if (!key || !value) return;
    const char* k = (*env)->GetStringUTFChars(env, key, NULL);
    const char* v = (*env)->GetStringUTFChars(env, value, NULL);
    if (k && v) {
        int idx = -1;
        for (int i = 0; i < opt_count; i++) if (strcmp(opt_keys[i], k) == 0) idx = i;
        if (idx < 0 && opt_count < MAX_CORE_OPTIONS) idx = opt_count++;
        if (idx >= 0) {
            strncpy(opt_keys[idx], k, sizeof(opt_keys[idx]) - 1);
            opt_keys[idx][sizeof(opt_keys[idx]) - 1] = '\0';
            strncpy(opt_values[idx], v, sizeof(opt_values[idx]) - 1);
            opt_values[idx][sizeof(opt_values[idx]) - 1] = '\0';
            vars_updated = true;
        }
    }
    if (k) (*env)->ReleaseStringUTFChars(env, key, k);
    if (v) (*env)->ReleaseStringUTFChars(env, value, v);
}

JNIEXPORT void JNICALL
Java_com_zakponeck_orangegba_Native_setSensorValue(JNIEnv* env, jclass clazz, jint id, jfloat value) {
    (void)env; (void)clazz;
    if (id >= 0 && id <= 6) sensor_values[id] = value;
}

JNIEXPORT void JNICALL
Java_com_zakponeck_orangegba_Native_setSensorsEnabled(JNIEnv* env, jclass clazz, jboolean enabled) {
    (void)env; (void)clazz;
    sensors_enabled = enabled == JNI_TRUE;
    if (!sensors_enabled) memset((void*)sensor_values, 0, sizeof(sensor_values));
}

JNIEXPORT jfloat JNICALL
Java_com_zakponeck_orangegba_Native_rumbleLevel(JNIEnv* env, jclass clazz) {
    (void)env; (void)clazz;
    return rumble_level;
}

JNIEXPORT void JNICALL
Java_com_zakponeck_orangegba_Native_setCameraFrame(JNIEnv* env, jclass clazz, jintArray argb, jint width, jint height) {
    (void)clazz;
    if (!argb || width <= 0 || height <= 0 || width > 1024 || height > 1024) return;
    jsize len = (*env)->GetArrayLength(env, argb);
    if (len < width * height) return;
    uint32_t* next = malloc((size_t)width * height * sizeof(uint32_t));
    if (!next) return;
    (*env)->GetIntArrayRegion(env, argb, 0, width * height, (jint*)next);
    free(camera_frame);
    camera_frame = next; camera_w = (unsigned)width; camera_h = (unsigned)height;
    if (camera_started && camera_core_frame)
        camera_core_frame(camera_frame, camera_w, camera_h, camera_w * sizeof(uint32_t));
    (void)camera_req_w; (void)camera_req_h;
}

JNIEXPORT jboolean JNICALL
Java_com_zakponeck_orangegba_Native_loadGame(JNIEnv* env, jclass clazz, jstring romPath) {
    (void)clazz;
    if (!R.load_game) return JNI_FALSE;
    const char* path = (*env)->GetStringUTFChars(env, romPath, NULL);
    if (!path) return JNI_FALSE;
    // Leer ROM completa (need_fullpath=false en mGBA)
    FILE* f = fopen(path, "rb");
    if (!f) { (*env)->ReleaseStringUTFChars(env, romPath, path); return JNI_FALSE; }
    fseek(f, 0, SEEK_END); long size = ftell(f); fseek(f, 0, SEEK_SET);
    if (size <= 0 || size > 64L * 1024 * 1024) {
        fclose(f);
        (*env)->ReleaseStringUTFChars(env, romPath, path);
        return JNI_FALSE;
    }
    void* data = malloc(size);
    if (!data || fread(data, 1, size, f) != (size_t)size) {
        fclose(f); free(data);
        (*env)->ReleaseStringUTFChars(env, romPath, path);
        return JNI_FALSE;
    }
    fclose(f);
    struct retro_game_info info = { path, data, (size_t)size, NULL };
    bool ok = R.load_game(&info);
    free(data);
    (*env)->ReleaseStringUTFChars(env, romPath, path);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_zakponeck_orangegba_Native_loadGameBytes(JNIEnv* env, jclass clazz, jbyteArray data, jstring romName) {
    (void)clazz;
    if (!R.load_game || !data) return JNI_FALSE;
    jsize size = (*env)->GetArrayLength(env, data);
    if (size <= 0 || size > 64L * 1024 * 1024) return JNI_FALSE;
    void* buf = malloc((size_t)size);
    if (!buf) return JNI_FALSE;
    (*env)->GetByteArrayRegion(env, data, 0, size, (jbyte*)buf);
    const char* name = romName ? (*env)->GetStringUTFChars(env, romName, NULL) : NULL;
    struct retro_game_info info = { name ? name : "rom.gba", buf, (size_t)size, NULL };
    bool ok = R.load_game(&info);
    if (name) (*env)->ReleaseStringUTFChars(env, romName, name);
    free(buf);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_zakponeck_orangegba_Native_runFrame(JNIEnv* env, jclass clazz) {
    (void)env; (void)clazz; if (R.run) R.run();
}

JNIEXPORT jint JNICALL
Java_com_zakponeck_orangegba_Native_copyFrame(JNIEnv* env, jclass clazz, jobject buffer) {
    (void)clazz;
    void* dst = (*env)->GetDirectBufferAddress(env, buffer);
    if (!dst) return 0;
    // Copiar filas respetando ancho real
    uint16_t* out = (uint16_t*)dst;
    for (unsigned y = 0; y < frame_h; y++)
        memcpy(out + y * frame_w, framebuf + y * MAX_W, frame_w * 2);
    return (jint)(frame_w | (frame_h << 16));
}

JNIEXPORT jint JNICALL
Java_com_zakponeck_orangegba_Native_drainAudio(JNIEnv* env, jclass clazz, jshortArray out) {
    (void)clazz;
    jsize cap = (*env)->GetArrayLength(env, out);
    int16_t tmp[8192];
    size_t want = (size_t)cap;
    if (want > sizeof(tmp) / sizeof(tmp[0])) want = sizeof(tmp) / sizeof(tmp[0]);
    pthread_mutex_lock(&audio_lock);
    size_t avail = (audio_head - audio_tail) & AUDIO_MASK;
    size_t n = avail < want ? avail : want;
    size_t first = AUDIO_CAP - audio_tail;
    if (first > n) first = n;
    memcpy(tmp, audio_buf + audio_tail, first * sizeof(int16_t));
    if (n > first) memcpy(tmp + first, audio_buf, (n - first) * sizeof(int16_t));
    audio_tail = (audio_tail + n) & AUDIO_MASK;
    pthread_mutex_unlock(&audio_lock);
    if (n) (*env)->SetShortArrayRegion(env, out, 0, (jsize)n, tmp);
    return (jint)n;
}

JNIEXPORT void JNICALL
Java_com_zakponeck_orangegba_Native_setButton(JNIEnv* env, jclass clazz, jint id, jboolean pressed) {
    (void)env; (void)clazz;
    if (id >= 0 && id < 16) buttons[id] = pressed ? 1 : 0;
}

JNIEXPORT void JNICALL
Java_com_zakponeck_orangegba_Native_reset(JNIEnv* env, jclass clazz) {
    (void)env; (void)clazz; if (R.reset) R.reset();
}

JNIEXPORT jbyteArray JNICALL
Java_com_zakponeck_orangegba_Native_serialize(JNIEnv* env, jclass clazz) {
    (void)clazz;
    if (!R.serialize_size || !R.serialize) return NULL;
    size_t size = R.serialize_size();
    if (!size) return NULL;
    void* buf = malloc(size);
    if (!buf || !R.serialize(buf, size)) { free(buf); return NULL; }
    jbyteArray arr = (*env)->NewByteArray(env, (jsize)size);
    if (arr) (*env)->SetByteArrayRegion(env, arr, 0, (jsize)size, (jbyte*)buf);
    free(buf);
    return arr;
}

JNIEXPORT jboolean JNICALL
Java_com_zakponeck_orangegba_Native_unserialize(JNIEnv* env, jclass clazz, jbyteArray data) {
    (void)clazz;
    if (!R.unserialize || !data) return JNI_FALSE;
    jsize size = (*env)->GetArrayLength(env, data);
    if (size <= 0) return JNI_FALSE;
    void* buf = malloc(size);
    if (!buf) return JNI_FALSE;
    (*env)->GetByteArrayRegion(env, data, 0, size, (jbyte*)buf);
    bool ok = R.unserialize(buf, size);
    free(buf);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jbyteArray JNICALL
Java_com_zakponeck_orangegba_Native_getSaveRam(JNIEnv* env, jclass clazz) {
    (void)clazz;
    if (!R.get_memory_size || !R.get_memory_data) return NULL;
    size_t size = R.get_memory_size(RETRO_MEMORY_SAVE_RAM);
    void* data = R.get_memory_data(RETRO_MEMORY_SAVE_RAM);
    if (!size || !data) return NULL;
    jbyteArray arr = (*env)->NewByteArray(env, (jsize)size);
    if (arr) (*env)->SetByteArrayRegion(env, arr, 0, (jsize)size, (jbyte*)data);
    return arr;
}

JNIEXPORT void JNICALL
Java_com_zakponeck_orangegba_Native_setSaveRam(JNIEnv* env, jclass clazz, jbyteArray data) {
    (void)clazz;
    if (!R.get_memory_size || !R.get_memory_data || !data) return;
    size_t size = R.get_memory_size(RETRO_MEMORY_SAVE_RAM);
    void* dst = R.get_memory_data(RETRO_MEMORY_SAVE_RAM);
    if (!size || !dst) return;
    jsize len = (*env)->GetArrayLength(env, data);
    if ((size_t)len > size) len = (jsize)size;
    (*env)->GetByteArrayRegion(env, data, 0, len, (jbyte*)dst);
}

JNIEXPORT void JNICALL
Java_com_zakponeck_orangegba_Native_unload(JNIEnv* env, jclass clazz) {
    (void)env; (void)clazz;
    if (R.unload_game) R.unload_game();
    if (R.deinit) R.deinit();
    frame_w = MAX_W; frame_h = MAX_H;
    memset((void*)buttons, 0, sizeof(buttons));
    pthread_mutex_lock(&audio_lock);
    audio_head = audio_tail = 0;
    pthread_mutex_unlock(&audio_lock);
}


JNIEXPORT jboolean JNICALL
Java_com_zakponeck_orangegba_Native_setCheat(JNIEnv* env, jclass clazz, jint index, jboolean enabled, jstring code) {
    (void)clazz;
    if (!R.cheat_set || !code) return JNI_FALSE;
    const char* text = (*env)->GetStringUTFChars(env, code, NULL);
    R.cheat_set((unsigned)index, enabled == JNI_TRUE, text);
    (*env)->ReleaseStringUTFChars(env, code, text);
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_zakponeck_orangegba_Native_resetCheats(JNIEnv* env, jclass clazz) {
    (void)env; (void)clazz;
    if (R.cheat_reset) R.cheat_reset();
}

/** Lee RAM del sistema (para Lua orange.peek y avisos RA locales). -1 si fuera de rango. */
JNIEXPORT jint JNICALL
Java_com_zakponeck_orangegba_Native_peekRam(JNIEnv* env, jclass clazz, jint offset) {
    (void)env; (void)clazz;
    if (!R.get_memory_size || !R.get_memory_data || offset < 0) return -1;
    size_t size = R.get_memory_size(RETRO_MEMORY_SYSTEM_RAM);
    uint8_t* data = (uint8_t*) R.get_memory_data(RETRO_MEMORY_SYSTEM_RAM);
    if (!size || !data || (size_t)offset >= size) return -1;
    return data[offset];
}
JNIEXPORT jint JNICALL
Java_com_zakponeck_orangegba_Native_ramSize(JNIEnv* env, jclass clazz) {
    (void)env; (void)clazz;
    if (!R.get_memory_size) return 0;
    return (jint) R.get_memory_size(RETRO_MEMORY_SYSTEM_RAM);
}
