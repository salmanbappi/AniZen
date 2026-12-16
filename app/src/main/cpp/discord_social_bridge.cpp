#define DISCORDPP_IMPLEMENTATION
#include "discordpp.h"

#include <android/log.h>
#include <jni.h>

#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cstdint>
#include <functional>
#include <future>
#include <memory>
#include <mutex>
#include <optional>
#include <queue>
#include <string>
#include <thread>

namespace {

constexpr const char* kLogTag = "AnizenDiscordSDK";

JavaVM* g_jvm = nullptr;
jclass g_bridgeClass = nullptr;
jmethodID g_onAuthResultMethod = nullptr;
jmethodID g_onTokenRefreshedMethod = nullptr;
jmethodID g_onStatusChangedMethod = nullptr;
jmethodID g_onTokenExpirationMethod = nullptr;
jmethodID g_onPresenceResultMethod = nullptr;

std::mutex g_initMutex;
std::mutex g_queueMutex;
std::queue<std::function<void()>> g_taskQueue;
std::atomic<bool> g_running{false};
std::thread g_sdkThread;
std::shared_ptr<discordpp::Client> g_client;

class ScopedJniEnv {
public:
    ScopedJniEnv() {
        if (!g_jvm) return;
        const jint status = g_jvm->GetEnv(reinterpret_cast<void**>(&env_), JNI_VERSION_1_6);
        if (status == JNI_EDETACHED) {
            if (g_jvm->AttachCurrentThread(&env_, nullptr) == JNI_OK) {
                attached_ = true;
            } else {
                env_ = nullptr;
            }
        } else if (status != JNI_OK) {
            env_ = nullptr;
        }
    }

    ~ScopedJniEnv() {
        if (attached_ && g_jvm) {
            g_jvm->DetachCurrentThread();
        }
    }

    JNIEnv* get() const { return env_; }

private:
    JNIEnv* env_ = nullptr;
    bool attached_ = false;
};

std::string jstringToStdString(JNIEnv* env, jstring value) {
    if (!value) return {};
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (!chars) return {};
    std::string out(chars);
    env->ReleaseStringUTFChars(value, chars);
    return out;
}

std::optional<std::string> jstringToOptional(JNIEnv* env, jstring value) {
    if (!value) return std::nullopt;
    std::string str = jstringToStdString(env, value);
    if (str.empty()) return std::nullopt;
    return str;
}

discordpp::StatusType mapStatusType(jint statusCode) {
    switch (statusCode) {
        case -1:
            return discordpp::StatusType::Dnd;
        case 0:
            return discordpp::StatusType::Idle;
        default:
            return discordpp::StatusType::Online;
    }
}

discordpp::ActivityTypes mapActivityType(jint activityType) {
    switch (activityType) {
        case 0:
            return discordpp::ActivityTypes::Playing;
        case 1:
            return discordpp::ActivityTypes::Streaming;
        case 2:
            return discordpp::ActivityTypes::Listening;
        case 3:
            return discordpp::ActivityTypes::Watching;
        default:
            return discordpp::ActivityTypes::Watching;
    }
}

void postToSdkThread(std::function<void()> task) {
    std::lock_guard<std::mutex> lock(g_queueMutex);
    g_taskQueue.push(std::move(task));
}

void invokeAuthCallback(
    jmethodID method,
    bool success,
    const std::string& accessToken,
    const std::string& refreshToken,
    int32_t expiresIn,
    const std::string& error
) {
    ScopedJniEnv jni;
    JNIEnv* env = jni.get();
    if (!env || !g_bridgeClass || !method) return;

    jstring jAccess = env->NewStringUTF(accessToken.c_str());
    jstring jRefresh = env->NewStringUTF(refreshToken.c_str());
    jstring jError = env->NewStringUTF(error.c_str());

    env->CallStaticVoidMethod(
        g_bridgeClass,
        method,
        static_cast<jboolean>(success ? JNI_TRUE : JNI_FALSE),
        jAccess,
        jRefresh,
        static_cast<jint>(expiresIn),
        jError
    );

    if (jAccess) env->DeleteLocalRef(jAccess);
    if (jRefresh) env->DeleteLocalRef(jRefresh);
    if (jError) env->DeleteLocalRef(jError);
}

void invokeStatusChanged(const std::string& status, const std::string& error, int32_t errorDetail) {
    ScopedJniEnv jni;
    JNIEnv* env = jni.get();
    if (!env || !g_bridgeClass || !g_onStatusChangedMethod) return;

    jstring jStatus = env->NewStringUTF(status.c_str());
    jstring jError = env->NewStringUTF(error.c_str());

    env->CallStaticVoidMethod(
        g_bridgeClass,
        g_onStatusChangedMethod,
        jStatus,
        jError,
        static_cast<jint>(errorDetail)
    );

    if (jStatus) env->DeleteLocalRef(jStatus);
    if (jError) env->DeleteLocalRef(jError);
}

void invokeTokenExpiration() {
    ScopedJniEnv jni;
    JNIEnv* env = jni.get();
    if (!env || !g_bridgeClass || !g_onTokenExpirationMethod) return;

    env->CallStaticVoidMethod(g_bridgeClass, g_onTokenExpirationMethod);
}

void invokePresenceResult(bool success, const std::string& error) {
    ScopedJniEnv jni;
    JNIEnv* env = jni.get();
    if (!env || !g_bridgeClass || !g_onPresenceResultMethod) return;

    jstring jError = env->NewStringUTF(error.c_str());
    env->CallStaticVoidMethod(
        g_bridgeClass,
        g_onPresenceResultMethod,
        static_cast<jboolean>(success ? JNI_TRUE : JNI_FALSE),
        jError
    );
    if (jError) env->DeleteLocalRef(jError);
}

void ensureSdkInitializedLocked() {
    if (g_client) return;

    g_client = std::make_shared<discordpp::Client>();

    g_client->AddLogCallback(
        [](auto message, auto severity) {
            const int prio = severity == discordpp::LoggingSeverity::Error
                ? ANDROID_LOG_ERROR
                : (severity == discordpp::LoggingSeverity::Warning ? ANDROID_LOG_WARN : ANDROID_LOG_INFO);
            __android_log_print(prio, kLogTag, "%s", message.c_str());
        },
        discordpp::LoggingSeverity::Info
    );

    g_client->SetStatusChangedCallback(
        [](discordpp::Client::Status status, discordpp::Client::Error error, int32_t errorDetail) {
            const std::string statusStr = discordpp::Client::StatusToString(status);
            const std::string errorStr = error != discordpp::Client::Error::None
                ? discordpp::Client::ErrorToString(error)
                : "";
            invokeStatusChanged(statusStr, errorStr, errorDetail);
        }
    );

    g_client->SetTokenExpirationCallback([]() {
        invokeTokenExpiration();
    });

    g_running.store(true);
    g_sdkThread = std::thread([]() {
        ScopedJniEnv threadJni;
        while (g_running.load()) {
            std::queue<std::function<void()>> localTasks;
            {
                std::lock_guard<std::mutex> lock(g_queueMutex);
                std::swap(localTasks, g_taskQueue);
            }
            while (!localTasks.empty()) {
                localTasks.front()();
                localTasks.pop();
            }
            discordpp::RunCallbacks();
            std::this_thread::sleep_for(std::chrono::milliseconds(16));
        }
    });
}

}  // namespace

extern "C" {

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    g_jvm = vm;
    return JNI_VERSION_1_6;
}

JNIEXPORT void JNICALL
Java_eu_kanade_tachiyomi_data_connections_discord_DiscordSocialSdk_nativeInit(
    JNIEnv* env,
    jclass clazz
) {
    std::lock_guard<std::mutex> lock(g_initMutex);
    if (!g_bridgeClass) {
        g_bridgeClass = reinterpret_cast<jclass>(env->NewGlobalRef(clazz));
        g_onAuthResultMethod = env->GetStaticMethodID(
            g_bridgeClass,
            "onAuthResult",
            "(ZLjava/lang/String;Ljava/lang/String;ILjava/lang/String;)V"
        );
        g_onTokenRefreshedMethod = env->GetStaticMethodID(
            g_bridgeClass,
            "onTokenRefreshed",
            "(ZLjava/lang/String;Ljava/lang/String;ILjava/lang/String;)V"
        );
        g_onStatusChangedMethod = env->GetStaticMethodID(
            g_bridgeClass,
            "onStatusChanged",
            "(Ljava/lang/String;Ljava/lang/String;I)V"
        );
        g_onTokenExpirationMethod = env->GetStaticMethodID(
            g_bridgeClass,
            "onTokenExpiration",
            "()V"
        );
        g_onPresenceResultMethod = env->GetStaticMethodID(
            g_bridgeClass,
            "onPresenceResult",
            "(ZLjava/lang/String;)V"
        );
    }
    ensureSdkInitializedLocked();
}

JNIEXPORT void JNICALL
Java_eu_kanade_tachiyomi_data_connections_discord_DiscordSocialSdk_nativeAuthorize(
    JNIEnv*,
    jclass,
    jlong applicationId
) {
    const uint64_t appId = static_cast<uint64_t>(applicationId);
    postToSdkThread([appId]() {
        if (!g_client) {
            invokeAuthCallback(g_onAuthResultMethod, false, "", "", 0, "Discord client not initialized");
            return;
        }
        auto codeVerifier = g_client->CreateAuthorizationCodeVerifier();
        discordpp::AuthorizationArgs args{};
        args.SetClientId(appId);
        args.SetScopes(discordpp::Client::GetDefaultPresenceScopes());
        args.SetCodeChallenge(codeVerifier.Challenge());

        g_client->Authorize(
            args,
            [appId, codeVerifier](
                discordpp::ClientResult result,
                std::string code,
                std::string redirectUri
            ) {
                if (!result.Successful()) {
                    invokeAuthCallback(g_onAuthResultMethod, false, "", "", 0, result.Error());
                    return;
                }
                g_client->GetToken(
                    appId,
                    code,
                    codeVerifier.Verifier(),
                    redirectUri,
                    [](discordpp::ClientResult tokenResult,
                       std::string accessToken,
                       std::string refreshToken,
                       discordpp::AuthorizationTokenType,
                       int32_t expiresIn,
                       std::string) {
                        if (!tokenResult.Successful()) {
                            invokeAuthCallback(g_onAuthResultMethod, false, "", "", 0, tokenResult.Error());
                            return;
                        }
                        invokeAuthCallback(g_onAuthResultMethod, true, accessToken, refreshToken, expiresIn, "");
                    }
                );
            }
        );
    });
}

JNIEXPORT void JNICALL
Java_eu_kanade_tachiyomi_data_connections_discord_DiscordSocialSdk_nativeConnectWithToken(
    JNIEnv* env,
    jclass,
    jstring jAccessToken,
    jint statusCode
) {
    std::string accessToken = jstringToStdString(env, jAccessToken);
    postToSdkThread([accessToken = std::move(accessToken), statusCode]() {
        if (!g_client || accessToken.empty()) return;
        const auto currentStatus = g_client->GetStatus();
        if (currentStatus != discordpp::Client::Status::Disconnected) {
            g_client->Disconnect();
        }
        g_client->UpdateToken(
            discordpp::AuthorizationTokenType::Bearer,
            accessToken,
            [statusCode](discordpp::ClientResult result) {
                if (!result.Successful()) {
                    invokeStatusChanged("Disconnected", result.Error(), 0);
                    return;
                }
                g_client->SetOnlineStatus(mapStatusType(statusCode), [](const discordpp::ClientResult&) {});
                g_client->Connect();
            }
        );
    });
}

JNIEXPORT void JNICALL
Java_eu_kanade_tachiyomi_data_connections_discord_DiscordSocialSdk_nativeRefreshToken(
    JNIEnv* env,
    jclass,
    jlong applicationId,
    jstring jRefreshToken
) {
    const uint64_t appId = static_cast<uint64_t>(applicationId);
    std::string refreshToken = jstringToStdString(env, jRefreshToken);
    postToSdkThread([appId, refreshToken = std::move(refreshToken)]() {
        if (!g_client || refreshToken.empty()) {
            invokeAuthCallback(g_onTokenRefreshedMethod, false, "", "", 0, "Missing refresh token");
            return;
        }
        g_client->RefreshToken(
            appId,
            refreshToken,
            [](discordpp::ClientResult result,
               std::string newAccessToken,
               std::string newRefreshToken,
               discordpp::AuthorizationTokenType,
               int32_t expiresIn,
               std::string) {
                if (!result.Successful()) {
                    invokeAuthCallback(g_onTokenRefreshedMethod, false, "", "", 0, result.Error());
                    return;
                }
                invokeAuthCallback(g_onTokenRefreshedMethod, true, newAccessToken, newRefreshToken, expiresIn, "");
            }
        );
    });
}

JNIEXPORT void JNICALL
Java_eu_kanade_tachiyomi_data_connections_discord_DiscordSocialSdk_nativeRevokeToken(
    JNIEnv* env,
    jclass,
    jlong applicationId,
    jstring jToken
) {
    const uint64_t appId = static_cast<uint64_t>(applicationId);
    std::string token = jstringToStdString(env, jToken);
    postToSdkThread([appId, token = std::move(token)]() {
        if (!g_client || token.empty()) return;
        g_client->RevokeToken(appId, token, [](const discordpp::ClientResult&) {});
    });
}

JNIEXPORT void JNICALL
Java_eu_kanade_tachiyomi_data_connections_discord_DiscordSocialSdk_nativeSetOnlineStatus(
    JNIEnv*,
    jclass,
    jint statusCode
) {
    postToSdkThread([statusCode]() {
        if (!g_client) return;
        g_client->SetOnlineStatus(mapStatusType(statusCode), [](const discordpp::ClientResult&) {});
    });
}

JNIEXPORT void JNICALL
Java_eu_kanade_tachiyomi_data_connections_discord_DiscordSocialSdk_nativeUpdateRichPresence(
    JNIEnv* env,
    jclass,
    jint activityType,
    jstring jName,
    jstring jDetails,
    jstring jState,
    jlong startSeconds,
    jlong endSeconds,
    jstring jLargeImage,
    jstring jLargeText,
    jstring jSmallImage,
    jstring jSmallText,
    jstring jButton1Label,
    jstring jButton1Url,
    jstring jButton2Label,
    jstring jButton2Url
) {
    auto name = jstringToOptional(env, jName);
    auto details = jstringToOptional(env, jDetails);
    auto state = jstringToOptional(env, jState);
    auto largeImage = jstringToOptional(env, jLargeImage);
    auto largeText = jstringToOptional(env, jLargeText);
    auto smallImage = jstringToOptional(env, jSmallImage);
    auto smallText = jstringToOptional(env, jSmallText);
    auto button1Label = jstringToOptional(env, jButton1Label);
    auto button1Url = jstringToOptional(env, jButton1Url);
    auto button2Label = jstringToOptional(env, jButton2Label);
    auto button2Url = jstringToOptional(env, jButton2Url);

    postToSdkThread([=]() {
        if (!g_client) return;

        discordpp::Activity activity{};
        activity.SetType(mapActivityType(activityType));
        if (name) activity.SetName(*name);
        if (details) {
            activity.SetDetails(*details);
            activity.SetStatusDisplayType(discordpp::StatusDisplayTypes::Details);
        }
        if (state) activity.SetState(*state);

        if (startSeconds > 0 || endSeconds > 0) {
            discordpp::ActivityTimestamps timestamps{};
            if (startSeconds > 0) timestamps.SetStart(static_cast<uint64_t>(startSeconds));
            if (endSeconds > 0) timestamps.SetEnd(static_cast<uint64_t>(endSeconds));
            activity.SetTimestamps(timestamps);
        }

        if (largeImage || smallImage) {
            discordpp::ActivityAssets assets{};
            if (largeImage) assets.SetLargeImage(*largeImage);
            if (largeText) assets.SetLargeText(*largeText);
            if (smallImage) assets.SetSmallImage(*smallImage);
            if (smallText) assets.SetSmallText(*smallText);
            activity.SetAssets(assets);
        }

        if (button1Label && button1Url) {
            discordpp::ActivityButton b1{};
            b1.SetLabel(*button1Label);
            b1.SetUrl(*button1Url);
            activity.AddButton(b1);
        }
        if (button2Label && button2Url) {
            discordpp::ActivityButton b2{};
            b2.SetLabel(*button2Label);
            b2.SetUrl(*button2Url);
            activity.AddButton(b2);
        }

        g_client->UpdateRichPresence(activity, [](const discordpp::ClientResult& result) {
            if (!result.Successful()) {
                invokePresenceResult(false, result.Error());
            } else {
                invokePresenceResult(true, "");
            }
        });
    });
}

JNIEXPORT void JNICALL
Java_eu_kanade_tachiyomi_data_connections_discord_DiscordSocialSdk_nativeClearRichPresence(
    JNIEnv*,
    jclass
) {
    postToSdkThread([]() {
        if (!g_client) return;
        g_client->ClearRichPresence();
    });
}

JNIEXPORT jobjectArray JNICALL
Java_eu_kanade_tachiyomi_data_connections_discord_DiscordSocialSdk_nativeGetCurrentUser(
    JNIEnv* env,
    jclass
) {
    if (!g_running.load()) return nullptr;

    struct UserSnapshot {
        bool valid = false;
        std::string id;
        std::string username;
        std::string displayName;
        std::string avatarHash;
    };

    auto promise = std::make_shared<std::promise<UserSnapshot>>();
    auto future = promise->get_future();

    postToSdkThread([promise]() {
        UserSnapshot snap;
        if (g_client) {
            if (auto user = g_client->GetCurrentUserV2()) {
                snap.valid = true;
                snap.id = std::to_string(user->Id());
                snap.username = user->Username();
                snap.displayName = user->DisplayName();
                if (auto avatar = user->Avatar()) {
                    snap.avatarHash = *avatar;
                }
            }
        }
        promise->set_value(std::move(snap));
    });

    if (future.wait_for(std::chrono::seconds(2)) != std::future_status::ready) {
        return nullptr;
    }

    const UserSnapshot snap = future.get();
    if (!snap.valid) return nullptr;

    jclass stringClass = env->FindClass("java/lang/String");
    jobjectArray result = env->NewObjectArray(4, stringClass, nullptr);

    jstring jId = env->NewStringUTF(snap.id.c_str());
    jstring jUsername = env->NewStringUTF(snap.username.c_str());
    jstring jDisplayName = env->NewStringUTF(snap.displayName.c_str());
    jstring jAvatarHash = env->NewStringUTF(snap.avatarHash.c_str());

    env->SetObjectArrayElement(result, 0, jId);
    env->SetObjectArrayElement(result, 1, jUsername);
    env->SetObjectArrayElement(result, 2, jDisplayName);
    env->SetObjectArrayElement(result, 3, jAvatarHash);

    env->DeleteLocalRef(jId);
    env->DeleteLocalRef(jUsername);
    env->DeleteLocalRef(jDisplayName);
    env->DeleteLocalRef(jAvatarHash);
    env->DeleteLocalRef(stringClass);

    return result;
}

JNIEXPORT void JNICALL
Java_eu_kanade_tachiyomi_data_connections_discord_DiscordSocialSdk_nativeDisconnect(
    JNIEnv*,
    jclass
) {
    postToSdkThread([]() {
        if (!g_client) return;
        g_client->ClearRichPresence();
        g_client->Disconnect();
    });
}

}  // extern "C"
