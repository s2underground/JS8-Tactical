#include <jni.h>

#include <chrono>
#include <condition_variable>
#include <cstdarg>
#include <cstdio>
#include <initializer_list>
#include <memory>
#include <mutex>
#include <string>
#include <thread>

#if defined(__ANDROID__)
#include <android/log.h>
#endif

#include "hamlib/rig.h"
#include "jni_jstring.hpp"

namespace {

struct HamlibRigHandle {
  RIG* rig = nullptr;
  std::mutex mutex;
};

struct RigOpenContext {
  RIG* rig = nullptr;
  std::mutex mutex;
  std::condition_variable cv;
  int result = RIG_OK;
  bool done = false;
  bool timed_out = false;
};

constexpr auto kRigOpenTimeout = std::chrono::milliseconds(5000);

// rig_open calls that timed out but are still running on their own thread. Each one goes on
// talking through the one Android serial bridge and, when it finally gives up, closes it: if
// the app has moved on to another port (or a new session) by then, that close lands on the port
// now in use (audit M1, Nov 25). Callers wait for these to finish before opening the bridge
// again (nativeWaitForPendingOpens).
std::mutex g_orphan_mutex;
std::condition_variable g_orphan_cv;
int g_orphan_opens = 0;

int hamlib_debug_callback(enum rig_debug_level_e level,
                          rig_ptr_t /*arg*/,
                          const char* format,
                          va_list ap) {
#if defined(__ANDROID__)
  if (!format) {
    return 0;
  }
  int priority = ANDROID_LOG_INFO;
  switch (level) {
    case RIG_DEBUG_BUG:
    case RIG_DEBUG_ERR:
      priority = ANDROID_LOG_ERROR;
      break;
    case RIG_DEBUG_WARN:
      priority = ANDROID_LOG_WARN;
      break;
    case RIG_DEBUG_VERBOSE:
      priority = ANDROID_LOG_VERBOSE;
      break;
    case RIG_DEBUG_TRACE:
      priority = ANDROID_LOG_DEBUG;
      break;
    case RIG_DEBUG_CACHE:
    case RIG_DEBUG_NONE:
    default:
      priority = ANDROID_LOG_INFO;
      break;
  }
  __android_log_vprint(priority, "HamlibDebug", format, ap);
  return 0;
#else
  (void)level;
  (void)format;
  (void)ap;
  return 0;
#endif
}

std::once_flag g_hamlib_loaded;
std::mutex g_last_error_mutex;
std::string g_last_error;

void ensure_hamlib_loaded() {
  rig_set_debug_callback(hamlib_debug_callback, nullptr);
  rig_set_debug_level(RIG_DEBUG_TRACE);
  rig_load_all_backends();
}

void set_last_error(const std::string& message) {
  std::lock_guard<std::mutex> lock(g_last_error_mutex);
  g_last_error = message;
}

std::string get_last_error() {
  std::lock_guard<std::mutex> lock(g_last_error_mutex);
  return g_last_error;
}

void log_error(const char* prefix, const char* detail) {
  std::string message = prefix ? prefix : "";
  if (detail && *detail) {
    message += detail;
  }
  set_last_error(message);
#if defined(__ANDROID__)
  __android_log_print(ANDROID_LOG_WARN, "HamlibRigControl", "%s", message.c_str());
#else
  (void)message;
#endif
}

void log_info(const char* fmt, ...) {
#if defined(__ANDROID__)
  if (!fmt) {
    return;
  }
  va_list args;
  va_start(args, fmt);
  __android_log_vprint(ANDROID_LOG_INFO, "HamlibRigControl", fmt, args);
  va_end(args);
#else
  (void)fmt;
#endif
}

std::string normalize_parity_value(const std::string& parity) {
  if (parity == "odd" || parity == "ODD") return "Odd";
  if (parity == "even" || parity == "EVEN") return "Even";
  return "None";
}

bool set_rig_conf_if_supported(RIG* rig,
                               std::initializer_list<const char*> keys,
                               const std::string& value,
                               bool fail_on_error,
                               const char* context) {
  if (!rig) return false;
  if (value.empty()) return false;

  for (const char* key : keys) {
    if (!key || !*key) continue;

    token_t token = rig_token_lookup(rig, key);
    if (token == RIG_CONF_END) continue;

    int ret = rig_set_conf(rig, token, value.c_str());
    if (ret == RIG_OK) {
      log_info("set_conf %s=%s", key, value.c_str());
      return true;
    }

    if (fail_on_error) {
      log_error(context, rigerror(ret));
      return false;
    }

    log_info("set_conf %s=%s failed: %s", key, value.c_str(), rigerror(ret));
  }

  return false;
}

rmode_t parse_mode(const std::string& mode_str) {
  if (mode_str == "USB") return RIG_MODE_USB;
  if (mode_str == "PKTUSB") return RIG_MODE_PKTUSB;
  if (mode_str == "LSB") return RIG_MODE_LSB;
  if (mode_str == "CW") return RIG_MODE_CW;
  if (mode_str == "AM") return RIG_MODE_AM;
  if (mode_str == "FM") return RIG_MODE_FM;
  return RIG_MODE_NONE;
}

jlong open_rig_with_path(int rig_model,
                         const std::string& path,
                         int baud_rate,
                         int data_bits,
                         int stop_bits,
                         const std::string& parity_value) {
  std::call_once(g_hamlib_loaded, ensure_hamlib_loaded);

  log_info("nativeOpen: model=%d path=%s baud=%d data=%d stop=%d",
           rig_model, path.c_str(), baud_rate, data_bits, stop_bits);

  if (rig_model <= 0) {
    log_error("Invalid rig model: ", "model <= 0");
    return 0;
  }

  RIG* rig = rig_init(static_cast<rig_model_t>(rig_model));
  if (!rig) {
    log_error("rig_init failed: ", "null rig");
    return 0;
  }
  log_info("rig_init ok: model=%d", rig_model);

  token_t path_token = rig_token_lookup(rig, "rig_pathname");
  if (path_token == RIG_CONF_END) {
    rig_cleanup(rig);
    log_error("rig_pathname token lookup failed: ", path.c_str());
    return 0;
  }

  int ret = rig_set_conf(rig, path_token, path.c_str());
  if (ret != RIG_OK) {
    rig_cleanup(rig);
    log_error("rig_set_conf failed: ", rigerror(ret));
    return 0;
  }
  log_info("rig_pathname=%s", path.c_str());

  const int normalized_baud = baud_rate > 0 ? baud_rate : 9600;
  const int normalized_data_bits = (data_bits == 7 || data_bits == 8) ? data_bits : 8;
  const int normalized_stop_bits = stop_bits == 2 ? 2 : 1;
  const std::string normalized_parity = normalize_parity_value(parity_value);

  set_rig_conf_if_supported(
      rig, {"serial_speed", "serial_rate"}, std::to_string(normalized_baud), false,
      "rig_set_conf(serial speed) failed: ");
  set_rig_conf_if_supported(
      rig, {"data_bits", "serial_data_bits"}, std::to_string(normalized_data_bits), false,
      "rig_set_conf(data bits) failed: ");
  set_rig_conf_if_supported(
      rig, {"stop_bits", "serial_stop_bits"}, std::to_string(normalized_stop_bits), false,
      "rig_set_conf(stop bits) failed: ");
  set_rig_conf_if_supported(
      rig, {"serial_parity", "parity"}, normalized_parity, false,
      "rig_set_conf(parity) failed: ");
  set_rig_conf_if_supported(
      rig, {"serial_handshake", "handshake"}, "None", false,
      "rig_set_conf(handshake) failed: ");

  log_info("serial params requested: baud=%d data=%d stop=%d parity=%s",
           normalized_baud,
           normalized_data_bits,
           normalized_stop_bits,
           normalized_parity.c_str());

  log_info("rig_open starting");
  auto open_ctx = std::make_shared<RigOpenContext>();
  open_ctx->rig = rig;

  std::thread open_thread([open_ctx]() {
    int open_ret = rig_open(open_ctx->rig);
    bool timed_out = false;
    {
      std::lock_guard<std::mutex> lock(open_ctx->mutex);
      open_ctx->result = open_ret;
      open_ctx->done = true;
      timed_out = open_ctx->timed_out;  // read under the lock the waiter set it under
    }
    open_ctx->cv.notify_one();

    if (timed_out) {
      if (open_ret == RIG_OK) {
        rig_close(open_ctx->rig);
      }
      rig_cleanup(open_ctx->rig);
      {
        std::lock_guard<std::mutex> lock(g_orphan_mutex);
        --g_orphan_opens;
      }
      g_orphan_cv.notify_all();
      log_info("timed-out rig_open finished and cleaned up");
    }
  });

  {
    std::unique_lock<std::mutex> lock(open_ctx->mutex);
    if (!open_ctx->cv.wait_for(lock, kRigOpenTimeout, [&open_ctx]() { return open_ctx->done; })) {
      open_ctx->timed_out = true;
      {
        std::lock_guard<std::mutex> orphan_lock(g_orphan_mutex);
        ++g_orphan_opens;
      }
      lock.unlock();
      log_error("rig_open timed out: ", "no response");
      open_thread.detach();
      return 0;
    }
    ret = open_ctx->result;
  }

  open_thread.join();

  if (ret != RIG_OK) {
    rig_cleanup(rig);
    log_error("rig_open failed: ", rigerror(ret));
    return 0;
  }
  log_info("rig_open ok");

  int transceive_ret = rig_set_func(rig, RIG_VFO_CURR, RIG_FUNC_TRANSCEIVE, 0);
  if (transceive_ret != RIG_OK && transceive_ret != -RIG_ENIMPL &&
      transceive_ret != -RIG_ENAVAIL) {
#if defined(__ANDROID__)
    __android_log_print(ANDROID_LOG_WARN, "HamlibRigControl",
                        "rig_set_func TRANSCEIVE failed: %s",
                        rigerror2(transceive_ret));
#endif
  }

  set_last_error("");

  auto* handle = new HamlibRigHandle();
  handle->rig = rig;
  return reinterpret_cast<jlong>(handle);
}

}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_js8call_core_HamlibRigControl_nativeOpen(JNIEnv* env,
                                                  jobject /*thiz*/,
                                                  jint rig_model,
                                                  jint device_id,
                                                  jint port_index,
                                                  jint baud_rate,
                                                  jint data_bits,
                                                  jint stop_bits,
                                                  jstring parity) {
  char path[64];
  snprintf(path, sizeof(path), "android-usb:%d:%d", device_id, port_index);

  std::string parity_value;
  if (parity) {
    const char* parity_str = env->GetStringUTFChars(parity, nullptr);
    parity_value = parity_str ? parity_str : "";
    if (parity_str) {
      env->ReleaseStringUTFChars(parity, parity_str);
    }
  }

  return open_rig_with_path(rig_model, path, baud_rate, data_bits, stop_bits, parity_value);
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_js8call_core_HamlibRigControl_nativeOpenWithPath(JNIEnv* env,
                                                          jobject /*thiz*/,
                                                          jint rig_model,
                                                          jstring serial_path,
                                                          jint baud_rate,
                                                          jint data_bits,
                                                          jint stop_bits,
                                                          jstring parity) {
  std::string path;
  if (serial_path) {
    const char* path_str = env->GetStringUTFChars(serial_path, nullptr);
    if (path_str) {
      path = path_str;
      env->ReleaseStringUTFChars(serial_path, path_str);
    }
  }
  if (path.empty()) {
    log_error("Invalid serial path: ", "empty");
    return 0;
  }

  std::string parity_value;
  if (parity) {
    const char* parity_str = env->GetStringUTFChars(parity, nullptr);
    parity_value = parity_str ? parity_str : "";
    if (parity_str) {
      env->ReleaseStringUTFChars(parity, parity_str);
    }
  }

  return open_rig_with_path(rig_model, path, baud_rate, data_bits, stop_bits, parity_value);
}

extern "C" JNIEXPORT void JNICALL
Java_com_js8call_core_HamlibRigControl_nativeClose(JNIEnv* /*env*/,
                                                   jobject /*thiz*/,
                                                   jlong handle_value) {
  if (!handle_value) return;
  std::unique_ptr<HamlibRigHandle> handle(
      reinterpret_cast<HamlibRigHandle*>(handle_value));
  {
    std::lock_guard<std::mutex> lock(handle->mutex);
    if (handle->rig) {
      rig_close(handle->rig);
      rig_cleanup(handle->rig);
      handle->rig = nullptr;
    }
  }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_js8call_core_HamlibRigControl_nativeSetFrequency(JNIEnv* /*env*/,
                                                          jobject /*thiz*/,
                                                          jlong handle_value,
                                                          jlong frequency_hz) {
  if (!handle_value || frequency_hz <= 0) return JNI_FALSE;
  auto* handle = reinterpret_cast<HamlibRigHandle*>(handle_value);
  std::lock_guard<std::mutex> lock(handle->mutex);
  if (!handle->rig) return JNI_FALSE;
  int ret = rig_set_freq(handle->rig, RIG_VFO_CURR, static_cast<freq_t>(frequency_hz));
  if (ret != RIG_OK) {
    log_error("rig_set_freq failed: ", rigerror(ret));
  }
  return ret == RIG_OK ? JNI_TRUE : JNI_FALSE;
}

// The radio's dial as it reports it, in Hz; -1 if it can't be read. Asks the radio itself:
// Hamlib's cache would only echo the frequency just set, which is what this is meant to check
// (issue #124: a 7,110 MHz entry was "set" while the radio stayed where it was).
extern "C" JNIEXPORT jlong JNICALL
Java_com_js8call_core_HamlibRigControl_nativeGetFrequency(JNIEnv* /*env*/,
                                                          jobject /*thiz*/,
                                                          jlong handle_value) {
  if (!handle_value) return -1;
  auto* handle = reinterpret_cast<HamlibRigHandle*>(handle_value);
  std::lock_guard<std::mutex> lock(handle->mutex);
  if (!handle->rig) return -1;
  int const saved_timeout = rig_get_cache_timeout_ms(handle->rig, HAMLIB_CACHE_FREQ);
  rig_set_cache_timeout_ms(handle->rig, HAMLIB_CACHE_ALL, 0);
  freq_t freq = 0;
  int ret = rig_get_freq(handle->rig, RIG_VFO_CURR, &freq);
  rig_set_cache_timeout_ms(handle->rig, HAMLIB_CACHE_ALL, saved_timeout);
  if (ret != RIG_OK) {
    log_error("rig_get_freq failed: ", rigerror(ret));
    return -1;
  }
  // 0 Hz, NaN or a figure past 1 THz is no reading at all
  if (!(freq > 0) || freq > 1e12) return -1;
  return static_cast<jlong>(freq + 0.5);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_js8call_core_HamlibRigControl_nativeSetPtt(JNIEnv* /*env*/,
                                                    jobject /*thiz*/,
                                                    jlong handle_value,
                                                    jboolean enabled) {
  if (!handle_value) return JNI_FALSE;
  auto* handle = reinterpret_cast<HamlibRigHandle*>(handle_value);
  std::lock_guard<std::mutex> lock(handle->mutex);
  if (!handle->rig) return JNI_FALSE;
  int ret = rig_set_ptt(handle->rig, RIG_VFO_CURR,
                        enabled == JNI_TRUE ? RIG_PTT_ON : RIG_PTT_OFF);
  if (ret != RIG_OK) {
    log_error("rig_set_ptt failed: ", rigerror(ret));
  }
  return ret == RIG_OK ? JNI_TRUE : JNI_FALSE;
}

// Waits up to [timeout_ms] for every timed-out rig_open to finish and clean up. True when none
// is left running.
extern "C" JNIEXPORT jboolean JNICALL
Java_com_js8call_core_HamlibRigControl_nativeWaitForPendingOpens(JNIEnv* /*env*/,
                                                                 jclass /*clazz*/,
                                                                 jlong timeout_ms) {
  std::unique_lock<std::mutex> lock(g_orphan_mutex);
  bool const clear = g_orphan_cv.wait_for(
      lock, std::chrono::milliseconds(timeout_ms < 0 ? 0 : timeout_ms), [] { return g_orphan_opens == 0; });
  return clear ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_js8call_core_HamlibRigControl_nativeGetLastError(JNIEnv* env,
                                                          jobject /*thiz*/) {
  std::string message = get_last_error();
  return js8tactical::to_jstring(env, message);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_js8call_core_HamlibRigControl_nativeSetMode(JNIEnv* env,
                                                    jobject /*thiz*/,
                                                    jlong handle_value,
                                                    jstring mode,
                                                    jint passband) {
  if (!handle_value || !mode) return JNI_FALSE;
  auto* handle = reinterpret_cast<HamlibRigHandle*>(handle_value);
  std::lock_guard<std::mutex> lock(handle->mutex);
  if (!handle->rig) return JNI_FALSE;

  const char* mode_cstr = env->GetStringUTFChars(mode, nullptr);
  std::string mode_str = mode_cstr ? mode_cstr : "";
  if (mode_cstr) {
    env->ReleaseStringUTFChars(mode, mode_cstr);
  }

  rmode_t rmode = parse_mode(mode_str);
  if (rmode == RIG_MODE_NONE) {
      // Just log warning, don't fail, maybe? No, fail.
      log_error("Invalid mode or not supported in mapping: ", mode_str.c_str());
      return JNI_FALSE;
  }

  pbwidth_t width = static_cast<pbwidth_t>(passband);

  int ret = rig_set_mode(handle->rig, RIG_VFO_CURR, rmode, width);
  if (ret != RIG_OK) {
    log_error("rig_set_mode failed: ", rigerror(ret));
  }
  return ret == RIG_OK ? JNI_TRUE : JNI_FALSE;
}
