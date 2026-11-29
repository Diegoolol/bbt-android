// ===== BBT: avisos de logros sin ralentizar el juego (insertado en ui/rex_app.cpp) =====
// Mientras exista el diálogo de avisos, el Presenter presenta desde el hilo de la interfaz y descarta
// fotogramas. El runtime lo creaba con el primer logro y no lo destruía nunca: aquí se destruye
// cuando termina de mostrarse el último aviso.
#include <atomic>
#include <chrono>
#include <thread>

REXCVAR_DEFINE_BOOL(bbt_achievement_toast, true, "UI",
                    "BBT: mostrar avisos de logros (el diálogo se destruye al terminar)");

namespace bbt_toast {
// Duración de cada aviso en pantalla, con margen (debe ser >= kDisplaySeconds del runtime).
constexpr int64_t kToastMs = 6000;
inline int64_t NowMs() {
  return std::chrono::duration_cast<std::chrono::milliseconds>(
             std::chrono::steady_clock::now().time_since_epoch())
      .count();
}
// Momento en que termina el último aviso en cola.
inline std::atomic<int64_t>& EndMs() {
  static std::atomic<int64_t> value{0};
  return value;
}
}  // namespace bbt_toast
// ===== fin BBT =====


// ===== BBT: aviso nativo de Android para los logros =====
// Un Toast lo dibuja el sistema en su propia capa: no afecta a la presentación de Vulkan.
REXCVAR_DEFINE_BOOL(bbt_achievement_native, true, "UI",
                    "BBT: mostrar los logros con un aviso nativo de Android");

#if defined(__ANDROID__)
#include <jni.h>
#include <SDL3/SDL_system.h>
namespace bbt_toast {
inline bool ShowAndroid(const std::string& label, uint32_t gamerscore) {
  JNIEnv* env = static_cast<JNIEnv*>(SDL_GetAndroidJNIEnv());
  jobject activity = static_cast<jobject>(SDL_GetAndroidActivity());
  if (!env || !activity) return false;
  bool ok = false;
  jclass cls = env->GetObjectClass(activity);
  jmethodID mid = cls ? env->GetMethodID(cls, "showAchievement", "(Ljava/lang/String;I)V") : nullptr;
  if (mid) {
    jstring text = env->NewStringUTF(label.c_str());
    env->CallVoidMethod(activity, mid, text, jint(gamerscore));
    if (text) env->DeleteLocalRef(text);
    ok = !env->ExceptionCheck();
  }
  if (env->ExceptionCheck()) env->ExceptionClear();
  if (cls) env->DeleteLocalRef(cls);
  env->DeleteLocalRef(activity);
  return ok;
}
}  // namespace bbt_toast
#endif
// ===== fin BBT =====
