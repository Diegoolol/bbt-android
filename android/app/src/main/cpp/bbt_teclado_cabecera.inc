// BBT: teclado nativo de Android para XamShowKeyboardUI (ver bbt_teclado.inc).
#if defined(__ANDROID__)
#include <jni.h>
#include <chrono>
#include <string>
#include <thread>
extern "C" void* SDL_GetAndroidJNIEnv(void);
extern "C" void* SDL_GetAndroidActivity(void);
#endif
