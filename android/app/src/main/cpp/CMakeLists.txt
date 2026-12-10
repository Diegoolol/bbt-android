cmake_minimum_required(VERSION 3.25)
project(bbt_android LANGUAGES C CXX)

get_filename_component(BBT_ROOT "${CMAKE_CURRENT_LIST_DIR}/../../../../.." ABSOLUTE)
if(NOT REXSDK_DIR)
    get_filename_component(REXSDK_DIR "${BBT_ROOT}/../nfsmw-android/sdk" ABSOLUTE)
endif()
set(REXSDK_DIR "${REXSDK_DIR}" CACHE PATH "Fuentes del SDK ReXGlue" FORCE)
set(SDL_SHARED ON CACHE BOOL "SDLActivity carga libSDL3.so" FORCE)
set(SDL_STATIC OFF CACHE BOOL "SDL compartido" FORCE)

add_subdirectory("${BBT_ROOT}" "bbt-app")
target_link_libraries(bbt PRIVATE rexgpu-xenos)
target_link_options(bbt PRIVATE "-Wl,-z,max-page-size=16384")

if(TARGET SDL3-shared)
    set_target_properties(SDL3-shared PROPERTIES OUTPUT_NAME SDL3 DEBUG_POSTFIX ""
        RELEASE_POSTFIX "" RELWITHDEBINFO_POSTFIX "" MINSIZEREL_POSTFIX "")
endif()

# Limitar trabajos en paralelo: el código recompilado necesita mucha RAM.
set_property(GLOBAL PROPERTY JOB_POOLS bbt_compile=4 bbt_link=1)
foreach(t bbt bbt_recomp rexruntime rexgpu-xenos)
    if(TARGET ${t})
        set_property(TARGET ${t} PROPERTY JOB_POOL_COMPILE bbt_compile)
        set_property(TARGET ${t} PROPERTY JOB_POOL_LINK bbt_link)
    endif()
endforeach()

# Android 17: libadrenotools (linkernsbypass) aborta al cargarse (SIGILL en resolve_linker_symbols).
# Se mantiene la librería rex_android_gpu_driver, pero con nuestro cargador (solo Vulkan del sistema)
# y sin libadrenotools entre sus dependencias.
if(TARGET rex_android_gpu_driver)
    set_property(TARGET rex_android_gpu_driver PROPERTY SOURCES
        "${CMAKE_CURRENT_LIST_DIR}/bbt_gpu_driver_sistema.cpp")
    set_property(TARGET rex_android_gpu_driver PROPERTY LINK_LIBRARIES android log dl)
endif()

# ---- Parches del SDK para GPU Mali (sin vertexPipelineStoresAndAtomics) ----
# Genera una copia modificada de un archivo del SDK y la usa en lugar del original en el target.
function(bbt_patch_sdk_source target file_rel match_regex original replacement)
    set(src "${REXSDK_DIR}/${file_rel}")
    file(READ "${src}" content)
    # BBT: si cambia el archivo del SDK, CMake se reconfigura y la copia parcheada se regenera.
    set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${src}")
    string(FIND "${content}" "${original}" pos)
    if(pos EQUAL -1)
        message(FATAL_ERROR "BBT: el texto a parchear ya no existe en ${file_rel}; revisa el parche")
    endif()
    string(REPLACE "${original}" "${replacement}" content "${content}")
    get_filename_component(name "${file_rel}" NAME)
    get_filename_component(dir "${src}" DIRECTORY)
    set(out "${CMAKE_CURRENT_BINARY_DIR}/bbt_patched_${name}")
    if(EXISTS "${out}")
        file(READ "${out}" previous)
    endif()
    if(NOT "${previous}" STREQUAL "${content}")
        file(WRITE "${out}" "${content}")
    endif()
    get_target_property(srcs ${target} SOURCES)
    get_target_property(srcdir ${target} SOURCE_DIR)
    set(new "")
    set(found FALSE)
    foreach(s IN LISTS srcs)
        if(s MATCHES "${match_regex}")
            set(found TRUE)
            continue()
        endif()
        if(IS_ABSOLUTE "${s}" OR s MATCHES "^\\$<")
            list(APPEND new "${s}")
        else()
            list(APPEND new "${srcdir}/${s}")
        endif()
    endforeach()
    if(NOT found)
        message(FATAL_ERROR "BBT: ${file_rel} no está en el target ${target}")
    endif()
    list(APPEND new "${out}")
    set_property(TARGET ${target} PROPERTY SOURCES "${new}")
    target_include_directories(${target} PRIVATE "${dir}")
endfunction()

# 1) Elegir el dispositivo: que la opción vulkan_require_vertex_pipeline_stores_and_atomics vuelva a contar.
bbt_patch_sdk_source(rexui "src/ui/vulkan/vulkan_device.cpp" "(^|/)vulkan/vulkan_device\\.cpp$"
    "    if (!supported_features.vertexPipelineStoresAndAtomics) {"
    "    if (!supported_features.vertexPipelineStoresAndAtomics &&\n        REXCVAR_GET(vulkan_require_vertex_pipeline_stores_and_atomics)) {")

# 2) Procesador de comandos: quitar el bloqueo de arranque (la ruta por compute shaders ya existe).
bbt_patch_sdk_source(rexgpu-xenos "src/graphics/vulkan/command_processor.cpp"
    "(^|/)vulkan/command_processor\\.cpp$"
    "  if (!device_properties.vertexPipelineStoresAndAtomics) {\n    REXGPU_ERROR("
    "  if (false && !device_properties.vertexPipelineStoresAndAtomics) {\n    REXGPU_ERROR(")

# ---- BBT: descompresión DXT por CPU en la caché de texturas (Mali) ----
function(bbt_patch_sdk_source_multi target file_rel match_regex)
    set(src "${REXSDK_DIR}/${file_rel}")
    file(READ "${src}" content)
    # BBT: si cambia el archivo del SDK, CMake se reconfigura y la copia parcheada se regenera.
    set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${src}")
    set(pairs ${ARGN})
    list(LENGTH pairs n)
    math(EXPR last "${n} - 1")
    foreach(i RANGE 0 ${last} 2)
        math(EXPR j "${i} + 1")
        list(GET pairs ${i} original)
        list(GET pairs ${j} replacement)
        string(FIND "${content}" "${original}" pos)
        if(pos EQUAL -1)
            message(FATAL_ERROR "BBT: el texto a parchear ya no existe en ${file_rel}: ${original}")
        endif()
        string(REPLACE "${original}" "${replacement}" content "${content}")
    endforeach()
    get_filename_component(name "${file_rel}" NAME)
    get_filename_component(dir "${src}" DIRECTORY)
    set(out "${CMAKE_CURRENT_BINARY_DIR}/bbt_patched_vk_${name}")
    if(EXISTS "${out}")
        file(READ "${out}" previous)
    endif()
    if(NOT "${previous}" STREQUAL "${content}")
        file(WRITE "${out}" "${content}")
    endif()
    get_target_property(srcs ${target} SOURCES)
    get_target_property(srcdir ${target} SOURCE_DIR)
    set(new "")
    set(found FALSE)
    foreach(s IN LISTS srcs)
        if(s MATCHES "${match_regex}")
            set(found TRUE)
            continue()
        endif()
        if(IS_ABSOLUTE "${s}" OR s MATCHES "^\\$<")
            list(APPEND new "${s}")
        else()
            list(APPEND new "${srcdir}/${s}")
        endif()
    endforeach()
    if(NOT found)
        message(FATAL_ERROR "BBT: ${file_rel} no está en el target ${target}")
    endif()
    list(APPEND new "${out}")
    set_property(TARGET ${target} PROPERTY SOURCES "${new}")
    target_include_directories(${target} PRIVATE "${dir}")
endfunction()

bbt_patch_sdk_source_multi(rexgpu-xenos "src/graphics/vulkan/texture_cache.cpp"
    "(^|/)vulkan/texture_cache\\.cpp$"
    "REXCVAR_DEFINE_BOOL(non_seamless_cube_map"
    "#include \"${CMAKE_CURRENT_LIST_DIR}/bbt_cpu_dxt_helpers.inc\"\nREXCVAR_DEFINE_BOOL(non_seamless_cube_map"
    "  VulkanCommandProcessor::ScratchBufferAcquisition scratch_buffer_acquisition("
    "#include \"${CMAKE_CURRENT_LIST_DIR}/bbt_cpu_dxt_load.inc\"\n  VulkanCommandProcessor::ScratchBufferAcquisition scratch_buffer_acquisition(")

# ---- BBT: destruir el diálogo de avisos de logros al terminar (evita el bajón de rendimiento) ----
bbt_patch_sdk_source_multi(bbt "src/ui/rex_app.cpp"
    "(^|/)rex_app\\.cpp$"
    "namespace rex {\n\n// --- ReXApp ---"
    "#include \"${CMAKE_CURRENT_LIST_DIR}/bbt_achievement_toast.inc\"\nnamespace rex {\n\n// --- ReXApp ---"
    "if (!achievement_notification_) {"
    "if (!achievement_notification_ && REXCVAR_GET(bbt_achievement_toast)) {"
    "CallInUIThreadDeferred([this, copia]() {"
    "CallInUIThreadDeferred([this, copia]() {\n#include \"${CMAKE_CURRENT_LIST_DIR}/bbt_achievement_android.inc\"\n"
    "achievement_notification_->Push(copia)"
    "achievement_notification_->Push(copia), [&] {\n#include \"${CMAKE_CURRENT_LIST_DIR}/bbt_achievement_toast_push.inc\"\n}()")

# ---- BBT: bucle de eventos sin espera activa en Android (SDLThread al 100%) ----
# Busca en qué objetivo se compila un archivo del SDK y le aplica los reemplazos.
function(bbt_patch_sdk_source_auto file_rel match_regex)
    foreach(t rexui rexruntime rexcore rexkernel rexsystem rexgpu-xenos bbt)
        if(TARGET ${t})
            get_target_property(srcs ${t} SOURCES)
            foreach(s IN LISTS srcs)
                if(s MATCHES "${match_regex}")
                    message(STATUS "BBT: ${file_rel} se compila en el target ${t}")
                    bbt_patch_sdk_source_multi(${t} "${file_rel}" "${match_regex}" ${ARGN})
                    return()
                endif()
            endforeach()
        endif()
    endforeach()
    message(FATAL_ERROR "BBT: no se encontró en qué target se compila ${file_rel}")
endfunction()

bbt_patch_sdk_source_auto("src/ui/windowed_app_context_sdl.cpp"
    "(^|/)windowed_app_context_sdl\\.cpp$"
    "    if (!SDL_WaitEvent(&event)) {"
    "#include \"${CMAKE_CURRENT_LIST_DIR}/bbt_sdl_wait.inc\"\n    if (false) {")

# Caché de shaders: el hilo de escritura solo volcaba los archivos al disco cuando se le pedía, y en
# Android el proceso muere sin cerrarlos: los shaders nuevos se perdían y la caché se recortaba en cada
# sesión (tirones al ver por primera vez un diálogo o una vista previa de nivel, en todas las sesiones).
# Ahora, cada vuelta del hilo vuelca al disco lo que haya escrito.
# WAIT_REG_MEM: esperar 100 µs en lugar de milisegundos entre comprobaciones (fps en las vistas previas).
# Sin punto y coma en los textos (CMake los usa como separador): el ';' original se conserva detrás.
bbt_patch_sdk_source_auto("src/graphics/command_processor.cpp"
    "(^|/)graphics/command_processor\\.cpp$"
    "          rex::thread::Sleep(std::chrono::milliseconds(wait / 0x100))"
    "#include \"${CMAKE_CURRENT_LIST_DIR}/bbt_wait_reg_mem.inc\"\n          (void)0")

bbt_patch_sdk_source_multi(rexgpu-xenos "src/graphics/vulkan/pipeline_cache.cpp"
    "(^|/)vulkan/pipeline_cache\\.cpp$"
    "    if (flush_shaders) {"
    "#include \"${CMAKE_CURRENT_LIST_DIR}/bbt_storage_flush.inc\"\n    if (flush_shaders) {"
    "  if (fread(&pipeline_storage_file_header,"
    "#include \"${CMAKE_CURRENT_LIST_DIR}/bbt_storage_seek_pipelines.inc\"\n  if (fread(&pipeline_storage_file_header,"
    "  if (fread(&shader_storage_file_header,"
    "#include \"${CMAKE_CURRENT_LIST_DIR}/bbt_storage_seek_shaders.inc\"\n  if (fread(&shader_storage_file_header,")

# Nombre del jugador: el runtime lo fija a "User"; ahora lo toma de BBT_USER_NAME si existe.
bbt_patch_sdk_source_auto("src/system/xam/user_profile.cpp"
    "(^|/)xam/user_profile\\.cpp$"
    "  name_ = \"User\""
    "#include \"${CMAKE_CURRENT_LIST_DIR}/bbt_user_name.inc\"\n  (void)0")

# Teclado: en Android, XamShowKeyboardUI muestra un diálogo nativo en lugar de la ventana de ImGui.
bbt_patch_sdk_source_auto("src/kernel/xam/xam_ui.cpp"
    "(^|/)xam/xam_ui\\.cpp$"
    "#include <rex/kernel/xam/private.h>"
    "#include \"${CMAKE_CURRENT_LIST_DIR}/bbt_teclado_cabecera.inc\"\n#include <rex/kernel/xam/private.h>"
    "  if (REXCVAR_GET(headless)) {\n    auto run = [default_text, buffer, buffer_length, buffer_size]() -> X_RESULT {"
    "#include \"${CMAKE_CURRENT_LIST_DIR}/bbt_teclado.inc\"\n  if (REXCVAR_GET(headless)) {\n    auto run = [default_text, buffer, buffer_length, buffer_size]() -> X_RESULT {")

# Playlists sin cabecera: ListContent comprobaba la lectura de la cabecera con XSUCCEEDED, que da por buena
# X_ERROR_FILE_NOT_FOUND (2, positivo). La entrada se quedaba con los datos de la anterior (nombre y carpeta), el
# juego la mostraba duplicada y, al borrar el "duplicado", borraba la playlist original. Ahora solo cuenta el éxito.
bbt_patch_sdk_source_auto("src/system/xam/content_manager.cpp"
    "(^|/)xam/content_manager\\.cpp$"
    "    if (XSUCCEEDED(ReadContentHeaderFile(rex::path_to_utf8(file_info.name), xuid, title_id,"
    "    if (X_ERROR_SUCCESS == (ReadContentHeaderFile(rex::path_to_utf8(file_info.name), xuid, title_id,")

# Experimento (teatro de la comunidad): con BBT_SIMULAR_LIVE=1, sesión de Xbox Live simulada y privilegios
# concedidos. Las funciones BbtSigninState y BbtPrivilegio van dentro del propio xam_user.cpp (bbt_live_decl.inc).
bbt_patch_sdk_source_auto("src/kernel/xam/xam_user.cpp"
    "(^|/)xam/xam_user\\.cpp$"
    "u32 XamUserGetSigninState_entry(u32 user_index) {"
    "#include \"${CMAKE_CURRENT_LIST_DIR}/bbt_live_decl.inc\"\nu32 XamUserGetSigninState_entry(u32 user_index) {"
    "      signin_state = user_profile->signin_state()"
    "      signin_state = BbtSigninState(user_profile->signin_state())"
    "  info->signin_state = user_profile->signin_state()"
    "  info->signin_state = BbtSigninState(user_profile->signin_state())"
    "games should hopefully not try to do stuff.\n  *out_value = 0"
    "games should hopefully not try to do stuff.\n  *out_value = BbtPrivilegio(mask, 0)")

# Mods por capas: después de indexar la carpeta del juego, los archivos de los mods activos ($HOME/mods_activos.txt)
# sustituyen a los del juego o se añaden (bbt_mods_capas.inc). Sin ese archivo no cambia nada. Sin punto y coma en
# los textos (el ';' original se conserva detrás).
bbt_patch_sdk_source_multi(rexfilesystem "src/filesystem/devices/host_path_device.cpp"
    "(^|/)devices/host_path_device\\.cpp$"
    "#include <algorithm>\n#include <atomic>\n#include <chrono>"
    "#include <algorithm>\n#include <atomic>\n#include <chrono>\n#include <cstdio>\n#include <cstdlib>\n#include <string>\n#include <vector>"
    "  const double ms =\n      std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - antes).count()"
    "#include \"${CMAKE_CURRENT_LIST_DIR}/bbt_mods_capas.inc\"\n  const double ms =\n      std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - antes).count()")

# Logros por jugador: achievements/<nombre>/58410A30.toml en lugar de un archivo para todos.
bbt_patch_sdk_source_auto("src/system/kernel_state.cpp"
    "(^|/)system/kernel_state\\.cpp$"
    "    achievement_manager_.SetUnlockSavePath(user_root / \"achievements\" /\n                                           fmt::format(\"{:08X}.toml\", title_id()))"
    "#include \"${CMAKE_CURRENT_LIST_DIR}/bbt_logros_por_jugador.inc\"\n    (void)0")
