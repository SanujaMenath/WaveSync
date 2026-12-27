
#include <jni.h>
#include <android/log.h>
#include <memory>
#include <mutex>
#include <string>
#include <unordered_map>

#include "AudioMixerEngine.h"
#include "DeckAudioEngine.h"

namespace {

    constexpr const char* JNI_LOG_TAG = "WaveSyncJNI";

    struct EngineRegistry {
        AudioMixerEngine mixer;

        std::mutex mutex;

        std::unordered_map<jlong, std::shared_ptr<DeckAudioEngine>> decks;
        std::unordered_map<jlong, size_t> deckSlots;

        jlong nextHandle = 1;

        ~EngineRegistry() {
            // Detach deck pointers first so no recovery path can reopen a
            // stream for a deck that is about to be freed, then stop the
            // shared stream while the deck objects are still alive.
            for (size_t i = 0; i < 2; ++i) {
                mixer.setDeck(i, nullptr);
            }

            mixer.stopStream();

            decks.clear();
            deckSlots.clear();
        }
    };

    EngineRegistry& registry() {
        static EngineRegistry instance;
        return instance;
    }

    std::shared_ptr<DeckAudioEngine> findDeck(jlong handle) {
        auto& reg = registry();

        std::lock_guard<std::mutex> lock(reg.mutex);

        auto it = reg.decks.find(handle);

        return (it != reg.decks.end()) ? it->second : nullptr;
    }

    size_t findDeckSlot(jlong handle) {
        auto& reg = registry();

        std::lock_guard<std::mutex> lock(reg.mutex);

        auto it = reg.deckSlots.find(handle);

        return (it != reg.deckSlots.end()) ? it->second : static_cast<size_t>(-1);
    }

} // namespace

extern "C"
JNIEXPORT jstring JNICALL
Java_com_wavesync_app_MainActivity_stringFromJNI(
        JNIEnv* env,
        jobject /* this */) {

    std::string message = "WaveSync Dual-Deck Mixer";
    return env->NewStringUTF(message.c_str());
}

// ============================================================
// DECK LIFECYCLE
// ============================================================

extern "C"
JNIEXPORT jlong JNICALL
Java_com_wavesync_app_audio_NativeAudioEngine_createDeckEngine(
        JNIEnv* /* env */,
        jobject /* this */,
        jint deckIndex) {

    if (deckIndex < 0 || deckIndex >= 2) {
        return 0;
    }

    auto& reg = registry();

    auto deck = std::make_shared<DeckAudioEngine>();
    DeckAudioEngine* rawPtr = deck.get();

    jlong handle = 0;

    {
        std::lock_guard<std::mutex> lock(reg.mutex);

        handle = reg.nextHandle++;

        if (handle <= 0) {
            reg.nextHandle = 1;
            handle = reg.nextHandle++;
        }

        reg.decks.emplace(handle, deck);
        reg.deckSlots.emplace(handle, static_cast<size_t>(deckIndex));
    }

    // Attach outside the registry lock: setDeck may briefly wait for an
    // in-flight audio callback that is using the previous pointer.
    reg.mixer.setDeck(static_cast<size_t>(deckIndex), rawPtr);

    return handle;
}

extern "C"
JNIEXPORT void JNICALL
Java_com_wavesync_app_audio_NativeAudioEngine_destroyDeckEngine(
        JNIEnv* /* env */,
        jobject /* this */,
        jlong handle) {

    auto& reg = registry();

    std::shared_ptr<DeckAudioEngine> deckToDestroy;

    {
        std::lock_guard<std::mutex> lock(reg.mutex);

        auto it = reg.decks.find(handle);

        if (it == reg.decks.end()) {
            return;
        }

        auto slotIt = reg.deckSlots.find(handle);

        const size_t slot = (slotIt != reg.deckSlots.end())
                ? slotIt->second
                : 0;

        if (slotIt != reg.deckSlots.end()) {
            reg.deckSlots.erase(slotIt);
        }

        deckToDestroy = it->second;
        reg.decks.erase(it);

        const bool noDecksRemain = reg.decks.empty();

        // setDeck(nullptr) waits until no audio callback is using the old
        // deck pointer. Detach before stopping so any pending recovery sees
        // that no deck is attached and cannot reopen a stream for it.
        // Keeping the registry lock prevents a concurrent create/start from
        // racing with the stopStream below.
        reg.mixer.setDeck(slot, nullptr);

        if (noDecksRemain) {
            reg.mixer.stopStream();
        }
    }

    if (deckToDestroy) {
        deckToDestroy->stop();
    }
    // deckToDestroy shared_ptr released here; stream/callback can no longer
    // reference this deck.
}

// ============================================================
// PLAYBACK CONTROL
// ============================================================

extern "C"
JNIEXPORT jboolean JNICALL
        Java_com_wavesync_app_audio_NativeAudioEngine_startDeck(
        JNIEnv* /* env */,
        jobject /* this */,
        jlong handle) {

auto deck = findDeck(handle);

if (!deck) return JNI_FALSE;

if (!registry().mixer.ensureStreamStarted()) {
return JNI_FALSE;
}

deck->start();

return JNI_TRUE;
}

extern "C"
JNIEXPORT void JNICALL
Java_com_wavesync_app_audio_NativeAudioEngine_pauseDeck(
        JNIEnv* /* env */,
jobject /* this */,
jlong handle) {

if (auto deck = findDeck(handle)) {
deck->pause();
}
}

extern "C"
JNIEXPORT void JNICALL
Java_com_wavesync_app_audio_NativeAudioEngine_resumeDeck(
        JNIEnv* /* env */,
jobject /* this */,
jlong handle) {

if (auto deck = findDeck(handle)) {
registry().mixer.ensureStreamStarted();
deck->resume();
}
}

extern "C"
JNIEXPORT void JNICALL
Java_com_wavesync_app_audio_NativeAudioEngine_stopDeck(
        JNIEnv* /* env */,
jobject /* this */,
jlong handle) {

if (auto deck = findDeck(handle)) {
deck->stop();
}
}

extern "C"
JNIEXPORT jboolean JNICALL
        Java_com_wavesync_app_audio_NativeAudioEngine_isDeckPlaying(
        JNIEnv* /* env */,
        jobject /* this */,
        jlong handle) {

auto deck = findDeck(handle);

return (deck && deck->isPlaying()) ? JNI_TRUE : JNI_FALSE;
}

extern "C"
JNIEXPORT jboolean JNICALL
        Java_com_wavesync_app_audio_NativeAudioEngine_isDeckPaused(
        JNIEnv* /* env */,
        jobject /* this */,
        jlong handle) {

auto deck = findDeck(handle);

return (deck && deck->isPaused()) ? JNI_TRUE : JNI_FALSE;
}

// ============================================================
// DECK VOLUME AND EQ
// ============================================================

extern "C"
JNIEXPORT void JNICALL
Java_com_wavesync_app_audio_NativeAudioEngine_setDeckVolume(
        JNIEnv* /* env */,
jobject /* this */,
jlong handle,
        jfloat volume) {

if (auto deck = findDeck(handle)) {
deck->setVolume(static_cast<float>(volume));
}
}

extern "C"
JNIEXPORT void JNICALL
Java_com_wavesync_app_audio_NativeAudioEngine_setDeckEq(
        JNIEnv* /* env */,
        jobject /* this */,
        jlong handle,
        jfloat lowDb,
        jfloat lowMidDb,
        jfloat midDb,
        jfloat highMidDb,
        jfloat highDb) {

if (auto deck = findDeck(handle)) {
deck->setEqGains(
static_cast<float>(lowDb),
static_cast<float>(lowMidDb),
static_cast<float>(midDb),
static_cast<float>(highMidDb),
static_cast<float>(highDb)
);
}
}

extern "C"
JNIEXPORT void JNICALL
Java_com_wavesync_app_audio_NativeAudioEngine_setDeckRate(
        JNIEnv* /* env */,
        jobject /* this */,
        jlong handle,
        jfloat rate) {

if (auto deck = findDeck(handle)) {
deck->setRate(static_cast<float>(rate));
}
}

extern "C"
JNIEXPORT jfloat JNICALL
Java_com_wavesync_app_audio_NativeAudioEngine_getDeckRate(
        JNIEnv* /* env */,
        jobject /* this */,
        jlong handle) {

auto deck = findDeck(handle);
return deck ? static_cast<jfloat>(deck->getRate()) : 1.0f;
}

// ============================================================
// AUDIO DATA STREAMING
// ============================================================

extern "C"
JNIEXPORT jint JNICALL
        Java_com_wavesync_app_audio_NativeAudioEngine_sendDeckAudioData(
        JNIEnv* env,
        jobject /* this */,
        jlong handle,
jfloatArray samples,
        jint offset,
jint length) {

if (samples == nullptr || length <= 0 || offset < 0) {
return 0;
}

const jsize arrayLength = env->GetArrayLength(samples);

if (offset >= arrayLength) {
return 0;
}

const jint safeLength =
        (offset + length > arrayLength)
        ? (arrayLength - offset)
        : length;

jfloat* data = env->GetFloatArrayElements(samples, nullptr);

if (data == nullptr) {
return 0;
}

auto deck = findDeck(handle);

size_t written = 0;

if (deck) {
written = deck->writeSamples(
        data + offset,
        static_cast<size_t>(safeLength)
);
}

env->ReleaseFloatArrayElements(samples, data, JNI_ABORT);

return static_cast<jint>(written);
}

extern "C"
JNIEXPORT void JNICALL
Java_com_wavesync_app_audio_NativeAudioEngine_clearDeckBuffer(
        JNIEnv* /* env */,
jobject /* this */,
jlong handle) {

if (auto deck = findDeck(handle)) {
deck->clearBuffer();
}
}

extern "C"
JNIEXPORT void JNICALL
Java_com_wavesync_app_audio_NativeAudioEngine_setDeckEndOfStream(
        JNIEnv* /* env */,
jobject /* this */,
jlong handle,
        jboolean eos) {

if (auto deck = findDeck(handle)) {
deck->setEndOfStream(eos == JNI_TRUE);
}
}

// ============================================================
// POSITION AND COMPLETION
// ============================================================

extern "C"
JNIEXPORT jboolean JNICALL
        Java_com_wavesync_app_audio_NativeAudioEngine_isDeckCompleted(
        JNIEnv* /* env */,
        jobject /* this */,
        jlong handle) {

auto deck = findDeck(handle);

return (deck && deck->isPlaybackCompleted())
? JNI_TRUE : JNI_FALSE;
}

extern "C"
JNIEXPORT jlong JNICALL
        Java_com_wavesync_app_audio_NativeAudioEngine_getDeckPositionMs(
        JNIEnv* /* env */,
        jobject /* this */,
        jlong handle) {

auto deck = findDeck(handle);

return deck
? static_cast<jlong>(deck->getPositionMs())
: 0;
}

extern "C"
JNIEXPORT void JNICALL
Java_com_wavesync_app_audio_NativeAudioEngine_setDeckBasePositionMs(
        JNIEnv* /* env */,
jobject /* this */,
jlong handle,
        jlong positionMs) {

if (auto deck = findDeck(handle)) {
deck->setBasePositionMs(static_cast<int64_t>(positionMs));
}
}

extern "C"
JNIEXPORT void JNICALL
Java_com_wavesync_app_audio_NativeAudioEngine_resetDeckPosition(
        JNIEnv* /* env */,
jobject /* this */,
jlong handle) {

if (auto deck = findDeck(handle)) {
deck->resetPosition();
}
}

// ============================================================
// MASTER MIXER CONTROLS
// ============================================================

extern "C"
JNIEXPORT void JNICALL
Java_com_wavesync_app_audio_NativeAudioEngine_setCrossfader(
        JNIEnv* /* env */,
jobject /* this */,
jfloat position) {

registry().mixer.setCrossfader(static_cast<float>(position));
}

extern "C"
JNIEXPORT void JNICALL
Java_com_wavesync_app_audio_NativeAudioEngine_setMasterVolume(
        JNIEnv* /* env */,
jobject /* this */,
jfloat volume) {

registry().mixer.setMasterVolume(static_cast<float>(volume));
}

extern "C"
JNIEXPORT jfloat JNICALL
Java_com_wavesync_app_audio_NativeAudioEngine_getMasterPeakLevel(
        JNIEnv* /* env */,
        jobject /* this */) {

    return static_cast<jfloat>(registry().mixer.consumePeakLevel());
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_com_wavesync_app_audio_NativeAudioEngine_recoverMixerStream(
        JNIEnv* /* env */,
        jobject /* this */) {

    return registry().mixer.recoverStream() ? JNI_TRUE : JNI_FALSE;
}

// ============================================================
// FILTER EFFECT
// ============================================================

extern "C"
JNIEXPORT void JNICALL
Java_com_wavesync_app_audio_NativeAudioEngine_setDeckFilter(
        JNIEnv* /* env */,
jobject /* this */,
jlong handle,
        jboolean enabled,
jint mode,
        jfloat cutoffNorm) {

if (auto deck = findDeck(handle)) {
deck->setFilter(
        enabled == JNI_TRUE,
static_cast<int>(mode),
static_cast<float>(cutoffNorm)
);
}
}

// ============================================================
// ECHO EFFECT
// ============================================================

extern "C"
JNIEXPORT void JNICALL
Java_com_wavesync_app_audio_NativeAudioEngine_setDeckEcho(
        JNIEnv* /* env */,
jobject /* this */,
jlong handle,
        jboolean enabled,
jfloat delayMs,
        jfloat feedback,
jfloat mix) {

if (auto deck = findDeck(handle)) {
deck->setEcho(
        enabled == JNI_TRUE,
static_cast<float>(delayMs),
static_cast<float>(feedback),
static_cast<float>(mix)
);
}
}

// ============================================================
// REVERB EFFECT
// ============================================================

extern "C"
JNIEXPORT void JNICALL
Java_com_wavesync_app_audio_NativeAudioEngine_setDeckReverb(
        JNIEnv* /* env */,
jobject /* this */,
jlong handle,
        jboolean enabled,
jfloat roomSize,
        jfloat decay,
jfloat mix) {

if (auto deck = findDeck(handle)) {
deck->setReverb(
        enabled == JNI_TRUE,
static_cast<float>(roomSize),
static_cast<float>(decay),
static_cast<float>(mix)
);
}
}

// ============================================================
// FLANGER EFFECT
// ============================================================

extern "C"
JNIEXPORT void JNICALL
Java_com_wavesync_app_audio_NativeAudioEngine_setDeckFlanger(
        JNIEnv* /* env */,
jobject /* this */,
jlong handle,
        jboolean enabled,
jfloat rateHz,
        jfloat depth,
jfloat mix) {

if (auto deck = findDeck(handle)) {
deck->setFlanger(
        enabled == JNI_TRUE,
static_cast<float>(rateHz),
static_cast<float>(depth),
static_cast<float>(mix)
);
}
}

// ============================================================
// RESET DECK EFFECTS
// ============================================================

extern "C"
JNIEXPORT void JNICALL
Java_com_wavesync_app_audio_NativeAudioEngine_resetDeckEffects(
        JNIEnv* /* env */,
jobject /* this */,
jlong handle) {

if (auto deck = findDeck(handle)) {
deck->resetEffects();
}
}

// ============================================================
// MIX RECORDING
// ============================================================

extern "C"
JNIEXPORT void JNICALL
Java_com_wavesync_app_audio_NativeAudioEngine_setRecordingCaptureEnabled(
        JNIEnv* /* env */,
        jobject /* this */,
        jboolean enabled) {

    auto& mixer = registry().mixer;

    const bool enable = (enabled == JNI_TRUE);

    if (enable) {
        // Start the shared output stream so silence is captured even when no
        // deck is currently playing. Stream start happens on the calling
        // (recording worker) thread, never inside the audio callback.
        if (!mixer.ensureStreamStarted(false)) {
            __android_log_print(
                    ANDROID_LOG_ERROR,
                    JNI_LOG_TAG,
                    "Failed to start audio stream for recording"
            );
        }
    }

    mixer.setRecordingCaptureEnabled(enable);
}

extern "C"
JNIEXPORT void JNICALL
Java_com_wavesync_app_audio_NativeAudioEngine_clearRecordingBuffer(
        JNIEnv* /* env */,
jobject /* this */) {

registry().mixer.clearRecordingBuffer();
}

extern "C"
JNIEXPORT jint JNICALL
        Java_com_wavesync_app_audio_NativeAudioEngine_readRecordedSamples(
        JNIEnv* env,
        jobject /* this */,
        jfloatArray dest,
jint maxSamples) {

if (dest == nullptr || maxSamples <= 0) {
return 0;
}

const jsize len = env->GetArrayLength(dest);
const jint safeMax = (maxSamples < len) ? maxSamples : len;

jfloat* ptr = env->GetFloatArrayElements(dest, nullptr);

if (ptr == nullptr) {
return 0;
}

const size_t readCount = registry().mixer.readRecordedSamples(
        ptr,
        static_cast<size_t>(safeMax)
);

env->ReleaseFloatArrayElements(dest, ptr, 0);

return static_cast<jint>(readCount);
}

extern "C"
JNIEXPORT jlong JNICALL
Java_com_wavesync_app_audio_NativeAudioEngine_getDroppedRecordedFrames(
        JNIEnv* /* env */,
        jobject /* this */) {

    return static_cast<jlong>(registry().mixer.getDroppedRecordedFrames());
}

// ============================================================
// LIMITER
// ============================================================

extern "C"
JNIEXPORT jboolean JNICALL
Java_com_wavesync_app_audio_NativeAudioEngine_isMasterLimiterActive(
        JNIEnv* /* env */,
        jobject /* this */) {

    return registry().mixer.isLimiterActive() ? JNI_TRUE : JNI_FALSE;
}

extern "C"
JNIEXPORT jfloat JNICALL
Java_com_wavesync_app_audio_NativeAudioEngine_consumeDeckLimiterReductionDb(
        JNIEnv* /* env */,
        jobject /* this */,
        jlong handle) {

    const size_t slot = findDeckSlot(handle);

    if (slot >= 2u) {
        return 0.0f;
    }

    return static_cast<jfloat>(
            registry().mixer.consumeDeckGainReductionDb(slot)
    );
}

// ============================================================
// MASTER OUTPUT SPECTRUM TAP
// ============================================================

extern "C"
JNIEXPORT jint JNICALL
Java_com_wavesync_app_audio_NativeAudioEngine_readMasterSpectrumSamples(
        JNIEnv* env,
        jobject /* this */,
        jfloatArray dest,
        jint maxSamples) {

    if (dest == nullptr || maxSamples < 2) {
        return 0;
    }

    const jsize len = env->GetArrayLength(dest);
    const jint safeMax = (maxSamples < len) ? maxSamples : len;

    jfloat* ptr = env->GetFloatArrayElements(dest, nullptr);

    if (ptr == nullptr) {
        return 0;
    }

    const size_t readCount = registry().mixer.readSpectrumSamples(
            ptr,
            static_cast<size_t>(safeMax)
    );

    env->ReleaseFloatArrayElements(dest, ptr, 0);

    return static_cast<jint>(readCount);
}
