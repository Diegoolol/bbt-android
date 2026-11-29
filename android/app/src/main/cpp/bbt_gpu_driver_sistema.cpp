// BBT: cargador de Vulkan sin libadrenotools.
// En Android 17, el arranque automático de linkernsbypass (libadrenotools) aborta con SIGILL
// al cargar la librería. Esta versión mantiene la misma función pero solo usa el Vulkan del sistema.
#include <rex/ui/vulkan/android_gpu_driver.h>
#include <android/log.h>
#include <dlfcn.h>

extern "C" void* rex_android_open_vulkan(const char* /*hooks*/, const char* /*temp*/,
                                         const char* /*directory*/, const char* library) {
  if (library && *library) {
    __android_log_print(ANDROID_LOG_WARN, "BBT-driver",
        "Controlador personalizado '%s' no disponible en esta compilación; se usa el del sistema",
        library);
  }
  return dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
}
