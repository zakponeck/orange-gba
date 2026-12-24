// Orange GBA — multijugador local (dos instancias, cable link emulado).
// Interfaz y puente propios; núcleo mGBA de Jeffrey Pfau (endrift) y
// colaboradores, bajo MPL-2.0. Se usan sus drivers lockstep oficiales
// (GBASIOLockstep / GBSIOLockstep) para el cable link.
#include <jni.h>
#include <pthread.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdlib.h>
#include <stdio.h>
#include <string.h>
#include <time.h>
#include <errno.h>
#include <limits.h>

#include <mgba/core/core.h>
#include <mgba/core/lockstep.h>
#include <mgba/core/thread.h>
#include <mgba/gba/interface.h>
#include <mgba/internal/gb/gb.h>
#include <mgba/internal/gb/sio/lockstep.h>
#include <mgba/internal/gba/sio/lockstep.h>
#include <mgba/internal/gb/sio/printer.h>
#include <mgba/gba/interface.h>
#include <mgba-util/audio-buffer.h>

#define MP_PLAYERS 4
#define MP_MAX_W 256
#define MP_MAX_H 224
#define MP_AUDIO_CAP (65536 * 2)

// Máscara lógica que manda Java.
enum {
    MP_KEY_A = 1 << 0, MP_KEY_B = 1 << 1, MP_KEY_SELECT = 1 << 2,
    MP_KEY_START = 1 << 3, MP_KEY_RIGHT = 1 << 4, MP_KEY_LEFT = 1 << 5,
    MP_KEY_UP = 1 << 6, MP_KEY_DOWN = 1 << 7, MP_KEY_R = 1 << 8,
    MP_KEY_L = 1 << 9
};

struct MpPlayer {
    int index;
    struct mCore* core;
    struct mCoreThread thread;
    struct mAVStream stream;
    mColor* videoBuffer;
    unsigned width, height;
    uint16_t frame[MP_MAX_W * MP_MAX_H];
    pthread_mutex_t frameLock;
    volatile uint32_t frameCount;
    volatile int keys;
    bool configInit;
    // GB lockstep bookkeeping (adaptado del MultiplayerController de mGBA)
    unsigned waitMask;
    int awake;
    int32_t cyclesPosted;
    // GBA lockstep
    struct GBASIOLockstepDriver gbaDriver;
    struct mLockstepUser gbaUser;
    // GB lockstep
    struct GBSIOLockstepNode gbNode;
};

static struct MpPlayer players[MP_PLAYERS];
static enum mPlatform mpPlatform = mPLATFORM_NONE;
static int mpCount = 0;
static int mpMode = 0; // 0 link, 1 printer GB, 2 e-Reader GBA
static struct GBPrinter mpPrinter;
static bool mpPrinterInit = false;
#define PRINT_CAP (160*1024)
static uint8_t printData[PRINT_CAP];
static volatile int printHeight = 0;
static volatile int printSeq = 0;
static pthread_mutex_t printLock = PTHREAD_MUTEX_INITIALIZER;
static void mpPrintCb(struct GBPrinter* pr, int height, const uint8_t* data) {
    (void) pr;
    if (height <= 0) return;
    int bytes = height * 160 / 4;
    if (bytes > PRINT_CAP) { height = PRINT_CAP * 4 / 160; bytes = height * 160 / 4; }
    pthread_mutex_lock(&printLock);
    memcpy(printData, data, bytes);
    printHeight = height;
    printSeq++;
    pthread_mutex_unlock(&printLock);
}
static struct GBASIOLockstepCoordinator gbaCoordinator;
static struct GBSIOLockstep gbLockstep;
static pthread_mutex_t gbLock = PTHREAD_MUTEX_INITIALIZER;
static volatile bool mpRunning = false;
static volatile bool mpPaused = false;
static struct timespec paceDeadline[MP_PLAYERS];
static bool paceInit[MP_PLAYERS] = {false, false, false, false};
static uint32_t lastCopiedFrame[MP_PLAYERS] = {0, 0, 0, 0};

// ---------- Netplay determinista (WiFi/internet, 2-4 jugadores) ----------
// Cada teléfono simula todas las instancias; solo viajan los botones,
// indexados por cuadro. Cada hilo espera a tener la entrada de todos
// los jugadores para el siguiente cuadro antes de aplicarla.
#define NET_RING 8192
#define NET_WAIT_SECONDS 5
static volatile bool netplay = false;
static volatile bool netAbort = false;
static int netInputs[MP_PLAYERS][NET_RING];
static volatile bool netHave[MP_PLAYERS][NET_RING];
static volatile uint32_t netFrame[MP_PLAYERS] = {0, 0, 0, 0};
static uint32_t netConsumed[MP_PLAYERS] = {0, 0, 0, 0};
static uint32_t netHash[MP_PLAYERS][1024];
static pthread_mutex_t netLock = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t netCond = PTHREAD_COND_INITIALIZER;
static volatile int audioPlayer = 0;

// Audio del jugador 1 (anillo estéreo int16)
static int16_t audioBuf[MP_AUDIO_CAP];
static size_t audioHead = 0, audioTail = 0;
static pthread_mutex_t audioLock = PTHREAD_MUTEX_INITIALIZER;

#define MP_AUDIO_MASK (MP_AUDIO_CAP - 1)
static void audioPush(const int16_t* samples, size_t count) {
    pthread_mutex_lock(&audioLock);
    size_t used = (audioHead - audioTail) & MP_AUDIO_MASK;
    size_t room = MP_AUDIO_CAP - 1 - used;
    if (count > room) count = room;
    size_t first = MP_AUDIO_CAP - audioHead;
    if (first > count) first = count;
    memcpy(audioBuf + audioHead, samples, first * sizeof(int16_t));
    if (count > first)
        memcpy(audioBuf, samples + first, (count - first) * sizeof(int16_t));
    audioHead = (audioHead + count) & MP_AUDIO_MASK;
    pthread_mutex_unlock(&audioLock);
}

// ---------- AV stream ----------
static void mpPostVideo(struct mAVStream* stream, const mColor* buffer, size_t stride) {
    struct MpPlayer* p = (struct MpPlayer*) ((char*) stream - offsetof(struct MpPlayer, stream));
    pthread_mutex_lock(&p->frameLock);
    unsigned w = p->width > MP_MAX_W ? MP_MAX_W : p->width;
    unsigned h = p->height > MP_MAX_H ? MP_MAX_H : p->height;
    for (unsigned y = 0; y < h; y++)
        memcpy(p->frame + y * MP_MAX_W, buffer + y * stride, w * sizeof(mColor));
    p->frameCount++;
    if (netplay) {
        uint32_t hash = 2166136261u ^ (w << 16) ^ h;
        for (unsigned y = 0; y < h; y += 2)
            for (unsigned x = 0; x < w; x += 4) {
                hash ^= p->frame[y * MP_MAX_W + x];
                hash *= 16777619u;
            }
        netHash[p->index][p->frameCount % 1024] = hash;
    }
    pthread_mutex_unlock(&p->frameLock);
}

static void mpPostAudio(struct mAVStream* stream, struct mAudioBuffer* buffer) {
    struct MpPlayer* p = (struct MpPlayer*) ((char*) stream - offsetof(struct MpPlayer, stream));
    int16_t tmp[4096];
    size_t avail;
    while ((avail = mAudioBufferAvailable(buffer)) > 0) {
        // mAudioBuffer cuenta frames estéreo: cada frame son 2 muestras.
        size_t want = avail > sizeof(tmp) / sizeof(tmp[0]) / 2 ?
                sizeof(tmp) / sizeof(tmp[0]) / 2 : avail;
        size_t got = mAudioBufferRead(buffer, tmp, want);
        if (!got) break;
        if (p->index == audioPlayer) audioPush(tmp, got * 2);
    }
}

// Ritmo: ambas pantallas a 59.7275 fps; el lockstep corrige la deriva.
static uint32_t mapKeys(enum mPlatform platform, int mask);

static void mpFrameCallback(struct mCoreThread* thread) {
    struct MpPlayer* p = (struct MpPlayer*) thread->userData;
    if (!p) return;
    if (netplay) {
        uint32_t next = ++netFrame[p->index];
        int total = mpCount > 0 ? mpCount : 2;
        pthread_mutex_lock(&netLock);
        struct timespec waitUntil;
        clock_gettime(CLOCK_REALTIME, &waitUntil);
        waitUntil.tv_sec += NET_WAIT_SECONDS;
        while (mpRunning && !netAbort) {
            bool ready = true;
            for (int i = 0; i < total; i++)
                if (!netHave[i][next % NET_RING]) { ready = false; break; }
            if (ready) break;
            int waitRet = pthread_cond_timedwait(&netCond, &netLock, &waitUntil);
            if (waitRet == ETIMEDOUT) {
                netAbort = true;
                pthread_cond_broadcast(&netCond);
                break;
            }
        }
        if (!mpRunning || netAbort) {
            pthread_mutex_unlock(&netLock);
            return;
        }
        int mask = netInputs[p->index][next % NET_RING];
        netConsumed[p->index] = next;
        bool allConsumed = true;
        for (int i = 0; i < total; i++)
            if (netConsumed[i] < next) { allConsumed = false; break; }
        if (allConsumed)
            for (int i = 0; i < total; i++) netHave[i][next % NET_RING] = false;
        pthread_mutex_unlock(&netLock);
        if (mpRunning && !netAbort)
            p->core->setKeys(p->core, mapKeys(mpPlatform, mask));
    }
    if (mpPaused) return;
    struct timespec now;
    clock_gettime(CLOCK_MONOTONIC, &now);
    if (!paceInit[p->index]) {
        paceDeadline[p->index] = now;
        paceInit[p->index] = true;
    }
    // 59.7275 fps en ambas pantallas; el lockstep corrige la deriva.
    paceDeadline[p->index].tv_nsec += 16742706L;
    if (paceDeadline[p->index].tv_nsec >= 1000000000L) {
        paceDeadline[p->index].tv_nsec -= 1000000000L;
        paceDeadline[p->index].tv_sec++;
    }
    long lagMs = (now.tv_sec - paceDeadline[p->index].tv_sec) * 1000L +
                 (now.tv_nsec - paceDeadline[p->index].tv_nsec) / 1000000L;
    if (lagMs > 100) { paceDeadline[p->index] = now; return; }
    if (lagMs < 0) clock_nanosleep(CLOCK_MONOTONIC, TIMER_ABSTIME, &paceDeadline[p->index], NULL);
}

// ---------- GBA lockstep user ----------
static void gbaSleep(struct mLockstepUser* user) {
    struct MpPlayer* p = (struct MpPlayer*) ((char*) user - offsetof(struct MpPlayer, gbaUser));
    mCoreThreadWaitFromThread(&p->thread);
}
static void gbaWake(struct mLockstepUser* user) {
    if (!mpRunning) return;
    struct MpPlayer* p = (struct MpPlayer*) ((char*) user - offsetof(struct MpPlayer, gbaUser));
    mCoreThreadStopWaiting(&p->thread);
}
static int gbaRequestedId(struct mLockstepUser* user) {
    struct MpPlayer* p = (struct MpPlayer*) ((char*) user - offsetof(struct MpPlayer, gbaUser));
    return p->index;
}

// ---------- GB lockstep callbacks (adaptados de mGBA Qt) ----------
static struct MpPlayer* gbPlayerByLockstepId(int id) {
    for (int i = 0; i < MP_PLAYERS; i++)
        if (players[i].gbNode.id == id) return &players[i];
    return &players[0];
}
static void gbLockCb(struct mLockstep* ls) { (void) ls; pthread_mutex_lock(&gbLock); }
static void gbUnlockCb(struct mLockstep* ls) { (void) ls; pthread_mutex_unlock(&gbLock); }
static bool gbSignalCb(struct mLockstep* ls, unsigned mask) {
    (void) ls;
    struct MpPlayer* master = gbPlayerByLockstepId(0);
    bool woke = false;
    master->waitMask &= ~mask;
    if (!master->waitMask && master->awake < 1) {
        mCoreThreadStopWaiting(&master->thread);
        master->awake = 1;
        woke = true;
    }
    return woke;
}
static bool gbWaitCb(struct mLockstep* ls, unsigned mask) {
    (void) ls;
    struct MpPlayer* master = gbPlayerByLockstepId(0);
    bool slept = false;
    master->waitMask |= mask;
    if (master->awake > 0) {
        mCoreThreadWaitFromThread(&master->thread);
        master->awake = 0;
        slept = true;
    }
    return slept;
}
static void gbAddCyclesCb(struct mLockstep* ls, int id, int32_t cycles) {
    (void) ls;
    if (!id) {
        struct MpPlayer* other = gbPlayerByLockstepId(1);
        other->cyclesPosted += cycles;
        if (other->awake < 1) other->gbNode.nextEvent += other->cyclesPosted;
        mCoreThreadStopWaiting(&other->thread);
        other->awake = 1;
    } else {
        gbPlayerByLockstepId(id)->cyclesPosted += cycles;
    }
}
static int32_t gbUseCyclesCb(struct mLockstep* ls, int id, int32_t cycles) {
    (void) ls;
    struct MpPlayer* p = gbPlayerByLockstepId(id);
    p->cyclesPosted -= cycles;
    if (p->cyclesPosted <= 0) {
        mCoreThreadWaitFromThread(&p->thread);
        p->awake = 0;
    }
    return p->cyclesPosted;
}
static int32_t gbUnusedCyclesCb(struct mLockstep* ls, int id) {
    (void) ls;
    return gbPlayerByLockstepId(id)->cyclesPosted;
}
static void gbUnloadCb(struct mLockstep* ls, int id) {
    (void) ls;
    if (id) {
        struct MpPlayer* p = gbPlayerByLockstepId(id);
        p->cyclesPosted = 0;
        struct MpPlayer* master = gbPlayerByLockstepId(0);
        master->waitMask &= ~(1u << id);
        if (!master->waitMask && master->awake < 1) {
            mCoreThreadStopWaiting(&master->thread);
            master->awake = 1;
        }
    } else {
        struct MpPlayer* other = gbPlayerByLockstepId(1);
        other->cyclesPosted += gbLockstep.players[0] ? gbLockstep.players[0]->eventDiff : 0;
        if (other->awake < 1) {
            other->gbNode.nextEvent += other->cyclesPosted;
            mCoreThreadStopWaiting(&other->thread);
            other->awake = 1;
        }
    }
}

// ---------- Motor ----------
static uint32_t mapKeys(enum mPlatform platform, int mask) {
    uint32_t keys = 0;
    if (platform == mPLATFORM_GBA) {
        if (mask & MP_KEY_A) keys |= 1u << 0;
        if (mask & MP_KEY_B) keys |= 1u << 1;
        if (mask & MP_KEY_SELECT) keys |= 1u << 2;
        if (mask & MP_KEY_START) keys |= 1u << 3;
        if (mask & MP_KEY_RIGHT) keys |= 1u << 4;
        if (mask & MP_KEY_LEFT) keys |= 1u << 5;
        if (mask & MP_KEY_UP) keys |= 1u << 6;
        if (mask & MP_KEY_DOWN) keys |= 1u << 7;
        if (mask & MP_KEY_R) keys |= 1u << 8;
        if (mask & MP_KEY_L) keys |= 1u << 9;
    } else {
        if (mask & MP_KEY_A) keys |= 1u << 0;
        if (mask & MP_KEY_B) keys |= 1u << 1;
        if (mask & MP_KEY_SELECT) keys |= 1u << 2;
        if (mask & MP_KEY_START) keys |= 1u << 3;
        if (mask & MP_KEY_RIGHT) keys |= 1u << 4;
        if (mask & MP_KEY_LEFT) keys |= 1u << 5;
        if (mask & MP_KEY_UP) keys |= 1u << 6;
        if (mask & MP_KEY_DOWN) keys |= 1u << 7;
    }
    return keys;
}

static void cleanupPlayer(struct MpPlayer* p) {
    if (p->core) {
        if (p->configInit) mCoreConfigDeinit(&p->core->config);
        p->core->deinit(p->core);
        p->core = NULL;
    }
    free(p->videoBuffer);
    p->videoBuffer = NULL;
}

// Devuelve: 0 = GBA, 1 = GB/GBC, -1 = error, -2 = plataformas mezcladas.
int orange_mp_load_n(const char** roms, const char** saves, int count, int mode) {
    if (mpRunning || count < 1 || count > MP_PLAYERS) return -1;
    memset(players, 0, sizeof(players));
    mpCount = count; mpMode = mode;
    for (int i = 0; i < count; i++) {
        struct MpPlayer* p = &players[i];
        p->index = i;
        p->awake = 1;
        pthread_mutex_init(&p->frameLock, NULL);
        p->core = mCoreFind(roms[i]);
        if (!p->core) goto fail;
        if (i == 0) mpPlatform = p->core->platform(p->core);
        else if (p->core->platform(p->core) != mpPlatform) {
            for (int j = 0; j <= i; j++) cleanupPlayer(&players[j]);
            mpPlatform = mPLATFORM_NONE; mpCount = 0;
            return -2;
        }
        p->core->init(p->core);
        mCoreInitConfig(p->core, "orange-gba-mp");
        p->configInit = true;
        mCoreConfigSetDefaultValue(&p->core->config, "idleOptimization", netplay ? "ignore" : "detect");
        mCoreConfigSetDefaultIntValue(&p->core->config, "audioSync", 0);
        mCoreConfigSetDefaultIntValue(&p->core->config, "videoSync", 0);
        mCoreConfigSetDefaultIntValue(&p->core->config, "rewindEnable", 0);
        mCoreConfigSetDefaultUIntValue(&p->core->config, "sampleRate", 48000);
        mCoreLoadConfig(p->core);
        p->core->baseVideoSize(p->core, &p->width, &p->height);
        if (p->width > MP_MAX_W) p->width = MP_MAX_W;
        if (p->height > MP_MAX_H) p->height = MP_MAX_H;
        p->videoBuffer = calloc((size_t) MP_MAX_W * MP_MAX_H, sizeof(mColor));
        if (!p->videoBuffer) goto fail;
        p->core->setVideoBuffer(p->core, p->videoBuffer, MP_MAX_W);
        p->core->setAudioBufferSize(p->core, 8192);
        memset(&p->stream, 0, sizeof(p->stream));
        p->stream.postVideoFrame = mpPostVideo;
        p->stream.postAudioBuffer = mpPostAudio;
        p->core->setAVStream(p->core, &p->stream);
        if (!mCoreLoadFile(p->core, roms[i])) goto fail;
        if (saves[i] && saves[i][0]) mCoreLoadSaveFile(p->core, saves[i], false);
        memset(&p->thread, 0, sizeof(p->thread));
        p->thread.core = p->core;
        p->thread.userData = p;
        p->thread.frameCallback = mpFrameCallback;
    }

    if (mpPlatform == mPLATFORM_GB && count > 2) goto fail; // MAX_GBS=2 en mGBA
    if (mode == 1) { // Game Boy Printer
        if (mpPlatform != mPLATFORM_GB || count != 1) goto fail;
        GBPrinterCreate(&mpPrinter);
        mpPrinter.print = mpPrintCb;
        mpPrinterInit = true;
        struct GB* gb = (struct GB*) players[0].core->board;
        GBSIOSetDriver(&gb->sio, &mpPrinter.d);
    } else if (mode == 2) { // e-Reader: cartucho GBA, carta se encola luego
        if (mpPlatform != mPLATFORM_GBA || count != 1) goto fail;
    } else if (mpPlatform == mPLATFORM_GBA) {
        GBASIOLockstepCoordinatorInit(&gbaCoordinator);
        for (int i = 0; i < count; i++) {
            struct MpPlayer* p = &players[i];
            memset(&p->gbaUser, 0, sizeof(p->gbaUser));
            p->gbaUser.sleep = gbaSleep;
            p->gbaUser.wake = gbaWake;
            p->gbaUser.requestedId = gbaRequestedId;
            GBASIOLockstepDriverCreate(&p->gbaDriver, &p->gbaUser);
            GBASIOLockstepCoordinatorAttach(&gbaCoordinator, &p->gbaDriver);
            p->core->setPeripheral(p->core, mPERIPH_GBA_LINK_PORT, &p->gbaDriver.d);
        }
    } else {
        memset(&gbLockstep, 0, sizeof(gbLockstep));
        mLockstepInit(&gbLockstep.d);
        gbLockstep.d.lock = gbLockCb;
        gbLockstep.d.unlock = gbUnlockCb;
        gbLockstep.d.signal = gbSignalCb;
        gbLockstep.d.wait = gbWaitCb;
        gbLockstep.d.addCycles = gbAddCyclesCb;
        gbLockstep.d.useCycles = gbUseCyclesCb;
        gbLockstep.d.unusedCycles = gbUnusedCyclesCb;
        gbLockstep.d.unload = gbUnloadCb;
        GBSIOLockstepInit(&gbLockstep);
        for (int i = 0; i < count; i++) {
            struct MpPlayer* p = &players[i];
            memset(&p->gbNode, 0, sizeof(p->gbNode));
            GBSIOLockstepNodeCreate(&p->gbNode);
            GBSIOLockstepAttachNode(&gbLockstep, &p->gbNode);
            struct GB* gb = (struct GB*) p->core->board;
            GBSIOSetDriver(&gb->sio, &p->gbNode.d);
        }
    }

    pthread_mutex_lock(&audioLock);
    audioHead = audioTail = 0;
    pthread_mutex_unlock(&audioLock);
    for (int i = 0; i < MP_PLAYERS; i++) { paceInit[i] = false; lastCopiedFrame[i] = 0; }
    mpPaused = false;
    mpRunning = true;
    // Jugadores extra primero para que el 1 (reloj) arranque con el cable listo.
    for (int i = count - 1; i >= 0; i--) mCoreThreadStart(&players[i].thread);
    return mpPlatform == mPLATFORM_GBA ? 0 : 1;
fail:
    for (int i = 0; i < count; i++) cleanupPlayer(&players[i]);
    mpPlatform = mPLATFORM_NONE; mpCount = 0;
    return -1;
}
int orange_mp_load(const char* rom1, const char* rom2, const char* save1, const char* save2) {
    const char* roms[2] = {rom1, rom2};
    const char* saves[2] = {save1, save2};
    return orange_mp_load_n(roms, saves, 2, 0);
}

void orange_mp_unload(void) {
    if (!mpRunning) return;
    mpRunning = false;
    netAbort = true;
    pthread_mutex_lock(&netLock);
    pthread_cond_broadcast(&netCond);
    pthread_mutex_unlock(&netLock);
    for (int i = 0; i < mpCount; i++) mCoreThreadEnd(&players[i].thread);
    for (int i = 0; i < mpCount; i++) mCoreThreadJoin(&players[i].thread);
    if (mpMode == 1 && mpPrinterInit) {
        struct GB* gb = (struct GB*) players[0].core->board;
        GBPrinterDonePrinting(&mpPrinter);
        GBSIOSetDriver(&gb->sio, NULL);
        mpPrinterInit = false;
    } else if (mpMode == 0 && mpPlatform == mPLATFORM_GBA) {
        for (int i = 0; i < mpCount; i++)
            players[i].core->setPeripheral(players[i].core, mPERIPH_GBA_LINK_PORT, NULL);
        for (int i = 0; i < mpCount; i++)
            GBASIOLockstepCoordinatorDetach(&gbaCoordinator, &players[i].gbaDriver);
        GBASIOLockstepCoordinatorDeinit(&gbaCoordinator);
    } else if (mpMode == 0 && mpPlatform == mPLATFORM_GB) {
        for (int i = 0; i < mpCount; i++) {
            struct GB* gb = (struct GB*) players[i].core->board;
            GBSIOSetDriver(&gb->sio, NULL);
        }
        for (int i = mpCount - 1; i >= 0; i--)
            GBSIOLockstepDetachNode(&gbLockstep, &players[i].gbNode);
        mLockstepDeinit(&gbLockstep.d);
    }
    for (int i = 0; i < mpCount; i++) {
        players[i].core->unloadROM(players[i].core);
        cleanupPlayer(&players[i]);
        pthread_mutex_destroy(&players[i].frameLock);
    }
    mpPlatform = mPLATFORM_NONE; mpCount = 0; mpMode = 0;
}

void orange_mp_set_keys(int player, int mask) {
    if (!mpRunning || player < 0 || player >= mpCount) return;
    players[player].keys = mask;
    players[player].core->setKeys(players[player].core, mapKeys(mpPlatform, mask));
}

void orange_mp_set_paused(bool paused) {
    if (!mpRunning || paused == mpPaused) return;
    mpPaused = paused;
    for (int i = 0; i < mpCount; i++) {
        if (paused) mCoreThreadPause(&players[i].thread);
        else mCoreThreadUnpause(&players[i].thread);
    }
    for (int i = 0; i < MP_PLAYERS; i++) paceInit[i] = false;
}

void orange_mp_reset(void) {
    if (!mpRunning) return;
    bool wasPaused = mpPaused;
    if (!wasPaused) orange_mp_set_paused(true);
    for (int i = 0; i < mpCount; i++) mCoreThreadInterrupt(&players[i].thread);
    for (int i = 0; i < mpCount; i++) players[i].core->reset(players[i].core);
    for (int i = 0; i < mpCount; i++) mCoreThreadContinue(&players[i].thread);
    if (!wasPaused) orange_mp_set_paused(false);
    for (int i = 0; i < MP_PLAYERS; i++) paceInit[i] = false;
}

int orange_mp_copy_frame(int player, void* dst) {
    if (!mpRunning || player < 0 || player >= mpCount || !dst) return 0;
    struct MpPlayer* p = &players[player];
    // Sin cuadro nuevo (pausa) no copiar ni repintar: ahorra batería.
    if (p->frameCount == lastCopiedFrame[player]) return 0;
    pthread_mutex_lock(&p->frameLock);
    lastCopiedFrame[player] = p->frameCount;
    uint16_t* out = (uint16_t*) dst;
    for (unsigned y = 0; y < p->height; y++)
        memcpy(out + y * p->width, p->frame + y * MP_MAX_W, p->width * sizeof(uint16_t));
    int wh = (int) (p->width | (p->height << 16));
    pthread_mutex_unlock(&p->frameLock);
    return wh;
}

int orange_mp_drain_audio(int16_t* out, int cap) {
    if (!out || cap <= 0) return 0;
    pthread_mutex_lock(&audioLock);
    size_t avail = (audioHead - audioTail) & MP_AUDIO_MASK;
    size_t n = avail < (size_t)cap ? avail : (size_t)cap;
    size_t first = MP_AUDIO_CAP - audioTail;
    if (first > n) first = n;
    memcpy(out, audioBuf + audioTail, first * sizeof(int16_t));
    if (n > first) memcpy(out + first, audioBuf, (n - first) * sizeof(int16_t));
    audioTail = (audioTail + n) & MP_AUDIO_MASK;
    pthread_mutex_unlock(&audioLock);
    return (int)n;
}

int orange_mp_audio_rate(void) {
    if (!mpRunning) return 32768;
    return (int) players[0].core->audioSampleRate(players[0].core);
}

uint32_t orange_mp_frame_count(int player) {
    if (player < 0 || player >= mpCount) return 0;
    return players[player].frameCount;
}

int orange_mp_connected(int player) {
    if (!mpRunning || player < 0 || player >= mpCount) return 0;
    if (mpMode != 0) return 0;
    if (mpPlatform == mPLATFORM_GBA)
        return players[player].gbaDriver.d.connectedDevices(&players[player].gbaDriver.d);
    return gbLockstep.d.attached - 1;
}

uint32_t orange_mp_read32(int player, uint32_t address) {
    if (!mpRunning || player < 0 || player >= mpCount) return 0;
    return players[player].core->busRead32(players[player].core, address);
}

void orange_mp_set_netplay(bool enabled) {
    netplay = enabled;
    netAbort = false;
    audioPlayer = 0;
    pthread_mutex_lock(&netLock);
    memset(netHave, 0, sizeof(netHave));
    memset(netInputs, 0, sizeof(netInputs));
    memset(netHash, 0, sizeof(netHash));
    for (int i = 0; i < MP_PLAYERS; i++) { netFrame[i] = 0; netConsumed[i] = 0; }
    pthread_cond_broadcast(&netCond);
    pthread_mutex_unlock(&netLock);
}

void orange_mp_abort_netplay(void) {
    pthread_mutex_lock(&netLock);
    netAbort = true;
    pthread_cond_broadcast(&netCond);
    pthread_mutex_unlock(&netLock);
}

void orange_mp_set_audio_player(int player) {
    if (player >= 0 && player < MP_PLAYERS) audioPlayer = player;
}

void orange_mp_push_input(int player, uint32_t frame, int mask) {
    if (player < 0 || player >= MP_PLAYERS) return;
    // Java transport usa frames no negativos; además evita que un frame
    // desfasado o gigantesco sobrescriba una posición válida del anillo.
    if (frame > (uint32_t) INT_MAX) return;
    uint32_t cursor = netFrame[player];
    if ((frame > cursor && frame - cursor >= NET_RING)
            || (cursor > frame && cursor - frame >= NET_RING)) return;
    pthread_mutex_lock(&netLock);
    netInputs[player][frame % NET_RING] = mask;
    netHave[player][frame % NET_RING] = true;
    pthread_cond_broadcast(&netCond);
    pthread_mutex_unlock(&netLock);
}

uint32_t orange_mp_net_frame(int player) {
    if (player < 0 || player >= MP_PLAYERS) return 0;
    return netFrame[player];
}

uint32_t orange_mp_frame_hash(int player, uint32_t frame) {
    if (player < 0 || player >= MP_PLAYERS) return 0;
    if (frame > (uint32_t) INT_MAX) return 0;
    return netHash[player][frame % 1024];
}

// ---------- JNI ----------
JNIEXPORT jint JNICALL
Java_com_zakponeck_orangegba_MultiplayerNative_load(JNIEnv* env, jclass clazz,
        jstring rom1, jstring rom2, jstring save1, jstring save2) {
    (void) clazz;
    const char* r1 = (*env)->GetStringUTFChars(env, rom1, NULL);
    const char* r2 = (*env)->GetStringUTFChars(env, rom2, NULL);
    const char* s1 = save1 ? (*env)->GetStringUTFChars(env, save1, NULL) : "";
    const char* s2 = save2 ? (*env)->GetStringUTFChars(env, save2, NULL) : "";
    int ret = orange_mp_load(r1, r2, s1, s2);
    (*env)->ReleaseStringUTFChars(env, rom1, r1);
    (*env)->ReleaseStringUTFChars(env, rom2, r2);
    if (save1) (*env)->ReleaseStringUTFChars(env, save1, s1);
    if (save2) (*env)->ReleaseStringUTFChars(env, save2, s2);
    return ret;
}

JNIEXPORT void JNICALL
Java_com_zakponeck_orangegba_MultiplayerNative_unload(JNIEnv* env, jclass clazz) {
    (void) env; (void) clazz; orange_mp_unload();
}

JNIEXPORT void JNICALL
Java_com_zakponeck_orangegba_MultiplayerNative_setKeys(JNIEnv* env, jclass clazz, jint player, jint mask) {
    (void) env; (void) clazz; orange_mp_set_keys(player, mask);
}

JNIEXPORT void JNICALL
Java_com_zakponeck_orangegba_MultiplayerNative_setPaused(JNIEnv* env, jclass clazz, jboolean paused) {
    (void) env; (void) clazz; orange_mp_set_paused(paused == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_zakponeck_orangegba_MultiplayerNative_reset(JNIEnv* env, jclass clazz) {
    (void) env; (void) clazz; orange_mp_reset();
}

JNIEXPORT jint JNICALL
Java_com_zakponeck_orangegba_MultiplayerNative_copyFrame(JNIEnv* env, jclass clazz, jint player, jobject buffer) {
    (void) clazz;
    void* dst = (*env)->GetDirectBufferAddress(env, buffer);
    return orange_mp_copy_frame(player, dst);
}

JNIEXPORT jint JNICALL
Java_com_zakponeck_orangegba_MultiplayerNative_drainAudio(JNIEnv* env, jclass clazz, jshortArray out) {
    (void) clazz;
    jsize cap = (*env)->GetArrayLength(env, out);
    int16_t tmp[8192];
    if (cap > (jsize) (sizeof(tmp) / sizeof(tmp[0]))) cap = sizeof(tmp) / sizeof(tmp[0]);
    int n = orange_mp_drain_audio(tmp, cap);
    if (n) (*env)->SetShortArrayRegion(env, out, 0, n, tmp);
    return n;
}

JNIEXPORT jint JNICALL
Java_com_zakponeck_orangegba_MultiplayerNative_audioRate(JNIEnv* env, jclass clazz) {
    (void) env; (void) clazz; return orange_mp_audio_rate();
}

JNIEXPORT jint JNICALL
Java_com_zakponeck_orangegba_MultiplayerNative_connected(JNIEnv* env, jclass clazz, jint player) {
    (void) env; (void) clazz; return orange_mp_connected(player);
}

JNIEXPORT void JNICALL
Java_com_zakponeck_orangegba_MultiplayerNative_setNetplay(JNIEnv* env, jclass clazz, jboolean enabled) {
    (void) env; (void) clazz; orange_mp_set_netplay(enabled == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_zakponeck_orangegba_MultiplayerNative_abortNetplay(JNIEnv* env, jclass clazz) {
    (void) env; (void) clazz; orange_mp_abort_netplay();
}

JNIEXPORT void JNICALL
Java_com_zakponeck_orangegba_MultiplayerNative_setAudioPlayer(JNIEnv* env, jclass clazz, jint player) {
    (void) env; (void) clazz; orange_mp_set_audio_player(player);
}

JNIEXPORT void JNICALL
Java_com_zakponeck_orangegba_MultiplayerNative_pushInput(JNIEnv* env, jclass clazz,
        jint player, jint frame, jint mask) {
    (void) env; (void) clazz; orange_mp_push_input(player, (uint32_t) frame, mask);
}

JNIEXPORT jint JNICALL
Java_com_zakponeck_orangegba_MultiplayerNative_netFrame(JNIEnv* env, jclass clazz, jint player) {
    (void) env; (void) clazz; return (jint) orange_mp_net_frame(player);
}

JNIEXPORT jint JNICALL
Java_com_zakponeck_orangegba_MultiplayerNative_frameHash(JNIEnv* env, jclass clazz, jint player, jint frame) {
    (void) env; (void) clazz; return (jint) orange_mp_frame_hash(player, (uint32_t) frame);
}

// ---------- Cuarta ronda: link 3-4, Printer, e-Reader ----------
JNIEXPORT jint JNICALL
Java_com_zakponeck_orangegba_MultiplayerNative_loadN(JNIEnv* env, jclass clazz,
        jobjectArray roms, jobjectArray saves, jint mode) {
    (void) clazz;
    jsize count = (*env)->GetArrayLength(env, roms);
    if (count < 1 || count > MP_PLAYERS) return -1;
    const char* r[MP_PLAYERS]; const char* sv[MP_PLAYERS];
    jstring jr[MP_PLAYERS]; jstring js[MP_PLAYERS];
    for (int i = 0; i < count; i++) {
        jr[i] = (jstring) (*env)->GetObjectArrayElement(env, roms, i);
        js[i] = (jstring) (*env)->GetObjectArrayElement(env, saves, i);
        r[i] = (*env)->GetStringUTFChars(env, jr[i], NULL);
        sv[i] = js[i] ? (*env)->GetStringUTFChars(env, js[i], NULL) : "";
    }
    int ret = orange_mp_load_n(r, sv, count, mode);
    for (int i = 0; i < count; i++) {
        (*env)->ReleaseStringUTFChars(env, jr[i], r[i]);
        if (js[i]) (*env)->ReleaseStringUTFChars(env, js[i], sv[i]);
    }
    return ret;
}
JNIEXPORT jint JNICALL
Java_com_zakponeck_orangegba_MultiplayerNative_printSeq(JNIEnv* env, jclass clazz) {
    (void) env; (void) clazz; return printSeq;
}
/** Copia la última tira impresa (2 bits/píxel, 160 de ancho); devuelve alto o 0. */
JNIEXPORT jint JNICALL
Java_com_zakponeck_orangegba_MultiplayerNative_copyPrint(JNIEnv* env, jclass clazz, jbyteArray out) {
    (void) clazz;
    pthread_mutex_lock(&printLock);
    int h = printHeight;
    int bytes = h * 160 / 4;
    if (h > 0 && bytes <= (*env)->GetArrayLength(env, out))
        (*env)->SetByteArrayRegion(env, out, 0, bytes, (const jbyte*) printData);
    else h = 0;
    pthread_mutex_unlock(&printLock);
    return h;
}
JNIEXPORT void JNICALL
Java_com_zakponeck_orangegba_MultiplayerNative_endPrint(JNIEnv* env, jclass clazz) {
    (void) env; (void) clazz;
    if (mpRunning && mpMode == 1 && mpPrinterInit) GBPrinterDonePrinting(&mpPrinter);
}
/** Encola una carta e-Reader cruda (.raw/.bin) en el cartucho GBA en curso. */
JNIEXPORT jboolean JNICALL
Java_com_zakponeck_orangegba_MultiplayerNative_queueEReaderCard(JNIEnv* env, jclass clazz, jbyteArray data) {
    (void) clazz;
    if (!mpRunning || mpMode != 2 || mpPlatform != mPLATFORM_GBA) return JNI_FALSE;
    jsize len = (*env)->GetArrayLength(env, data);
    if (len <= 0 || len > 1024 * 1024) return JNI_FALSE;
    jbyte* buf = (*env)->GetByteArrayElements(env, data, NULL);
    if (!buf) return JNI_FALSE;
    bool wasPaused = mpPaused;
    if (!wasPaused) orange_mp_set_paused(true);
    mCoreThreadInterrupt(&players[0].thread);
    GBACartEReaderQueueCard((struct GBA*) players[0].core->board, buf, (size_t) len);
    mCoreThreadContinue(&players[0].thread);
    if (!wasPaused) orange_mp_set_paused(false);
    (*env)->ReleaseByteArrayElements(env, data, buf, JNI_ABORT);
    return JNI_TRUE;
}
/** Escanea imagen de carta e-Reader (ARGB) y devuelve .raw, o null si no se reconoce. */
JNIEXPORT jbyteArray JNICALL
Java_com_zakponeck_orangegba_MultiplayerNative_scanEReaderImage(JNIEnv* env, jclass clazz,
        jintArray argb, jint width, jint height, jstring outPath) {
    (void) clazz;
    if (width <= 0 || height <= 0 || width > 4096 || height > 4096) return NULL;
    jint* px = (*env)->GetIntArrayElements(env, argb, NULL);
    if (!px) return NULL;
    // EReaderScanLoadImage espera RGB de 3 bytes/píxel en orden de memoria.
    uint8_t* rgb = malloc((size_t) width * height * 3);
    if (!rgb) { (*env)->ReleaseIntArrayElements(env, argb, px, JNI_ABORT); return NULL; }
    for (int i = 0; i < width * height; i++) {
        rgb[i * 3 + 0] = (px[i] >> 16) & 0xFF;
        rgb[i * 3 + 1] = (px[i] >> 8) & 0xFF;
        rgb[i * 3 + 2] = px[i] & 0xFF;
    }
    (*env)->ReleaseIntArrayElements(env, argb, px, JNI_ABORT);
    struct EReaderScan* scan = EReaderScanLoadImage(rgb, width, height, width * 3);
    free(rgb);
    if (!scan) return NULL;
    jbyteArray result = NULL;
    if (EReaderScanCard(scan)) {
        const char* path = (*env)->GetStringUTFChars(env, outPath, NULL);
        if (EReaderScanSaveRaw(scan, path, false)) {
            FILE* f = fopen(path, "rb");
            if (f) {
                fseek(f, 0, SEEK_END); long len = ftell(f); fseek(f, 0, SEEK_SET);
                if (len > 0 && len <= 1024 * 1024) {
                    result = (*env)->NewByteArray(env, (jsize) len);
                    jbyte* tmp = malloc(len);
                    if (tmp && fread(tmp, 1, len, f) == (size_t) len)
                        (*env)->SetByteArrayRegion(env, result, 0, (jsize) len, tmp);
                    free(tmp);
                }
                fclose(f);
            }
        }
        (*env)->ReleaseStringUTFChars(env, outPath, path);
    }
    EReaderScanDestroy(scan);
    return result;
}
JNIEXPORT jint JNICALL
Java_com_zakponeck_orangegba_MultiplayerNative_read32(JNIEnv* env, jclass clazz, jint player, jint address) {
    (void) env; (void) clazz;
    return (jint) orange_mp_read32(player, (uint32_t) address);
}
