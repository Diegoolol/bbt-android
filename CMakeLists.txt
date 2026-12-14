# BattleBlock Theater - ReXGlue (SDK de nfsmw-android)
cmake_minimum_required(VERSION 3.25)
project(bbt LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 23)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

if(ANDROID)
    set(REXGLUE_USE_D3D12 OFF CACHE BOOL "Android usa Vulkan" FORCE)
    set(REXGLUE_USE_VULKAN ON CACHE BOOL "Android usa Vulkan" FORCE)
endif()
set(REXGLUE_ENABLE_TRACY OFF CACHE BOOL "Sin profiler" FORCE)
set(REXGLUE_ENABLE_FIDELITYFX OFF CACHE BOOL "Primer APK" FORCE)
set(REXGLUE_BUILD_TESTS OFF CACHE BOOL "Solo el juego" FORCE)
set(REXGLUE_VERSION_OVERRIDE "0.10.0-dev.android" CACHE STRING "SDK local")
set(REXGLUE_RECOMP_DEBUG_INFO "none" CACHE STRING "Compilación pequeña")

include(generated/rexglue.cmake)

# Que el SDK deje sus binarios en nuestra carpeta de compilación y no en su código fuente.
function(bbt_stage_sdk_outputs directory)
    get_property(local_targets DIRECTORY "${directory}" PROPERTY BUILDSYSTEM_TARGETS)
    foreach(local_target IN LISTS local_targets)
        get_target_property(local_type ${local_target} TYPE)
        if(NOT local_type STREQUAL "INTERFACE_LIBRARY" AND NOT local_type STREQUAL "UTILITY")
            set_target_properties(${local_target} PROPERTIES
                RUNTIME_OUTPUT_DIRECTORY "${CMAKE_BINARY_DIR}/sdk-bin"
                LIBRARY_OUTPUT_DIRECTORY "${CMAKE_BINARY_DIR}/sdk-bin"
                ARCHIVE_OUTPUT_DIRECTORY "${CMAKE_BINARY_DIR}/sdk-bin")
        endif()
    endforeach()
    get_property(child_directories DIRECTORY "${directory}" PROPERTY SUBDIRECTORIES)
    foreach(child_directory IN LISTS child_directories)
        bbt_stage_sdk_outputs("${child_directory}")
    endforeach()
endfunction()
if(REXSDK_DIR)
    bbt_stage_sdk_outputs("${REXSDK_DIR}")
endif()

set(BBT_SOURCES src/main.cpp src/bbt_hooks.cpp src/bbt_lua.cpp)
# BBT_LUA: Lua 5.4 (licencia MIT, third_party/lua) para los scripts de los mods.
file(GLOB BBT_LUA_SOURCES CONFIGURE_DEPENDS third_party/lua/*.c)
list(FILTER BBT_LUA_SOURCES EXCLUDE REGEX "(^|/)(lua|luac|onelua|ltests)\\.c$")
add_library(bbt_lua_core STATIC ${BBT_LUA_SOURCES})
target_include_directories(bbt_lua_core PUBLIC "${CMAKE_CURRENT_SOURCE_DIR}/third_party/lua")
target_compile_definitions(bbt_lua_core PRIVATE LUA_USE_POSIX)
set_target_properties(bbt_lua_core PROPERTIES POSITION_INDEPENDENT_CODE ON)
# Renderizador nativo experimental (adaptado de BattleBlockRecomp-NX, GPL-3.0): sustituye la emulación
# de la GPU de la Xbox 360. Se activa en tiempo de ejecución con --bbt_native_renderer=true.
option(BBT_NATIVE_RENDERER "Compilar el renderizador nativo experimental" ON)
if(BBT_NATIVE_RENDERER)
    file(GLOB BBT_NATIVE_SOURCES CONFIGURE_DEPENDS src/native_nx/*.cpp src/native_nx/compat/src/*.cpp)
    list(APPEND BBT_SOURCES ${BBT_NATIVE_SOURCES})
endif()
if(ANDROID)
    add_library(bbt SHARED ${BBT_SOURCES})
    set_target_properties(bbt PROPERTIES OUTPUT_NAME main)   # SDL carga libmain.so
else()
    add_executable(bbt ${BBT_SOURCES})
endif()
target_include_directories(bbt PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}" "${CMAKE_CURRENT_SOURCE_DIR}/src")
target_link_libraries(bbt PRIVATE bbt_lua_core)
if(BBT_NATIVE_RENDERER)
    target_compile_definitions(bbt PRIVATE BBT_NATIVE_RENDERER=1 BATTLEBLOCK_NATIVE_RENDERER=1 XXH_INLINE_ALL=1 BATTLEBLOCK_NX_RENDERER_DEFAULT="xenos")
    target_include_directories(bbt PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/src/native_nx/compat")
    # Bibliotecas de terceros del runtime que usa el renderizador nativo.
    target_include_directories(bbt PRIVATE "/home/diego/ref/nfsmw-android/sdk/thirdparty/xxHash" "/home/diego/ref/nfsmw-android/sdk/thirdparty/glslang")
endif()

rexglue_setup_target(bbt GPU_PLUGINS xenos)

if(ANDROID)
    # Punto de entrada propio para Android (selecciona la app "bbt").
    get_target_property(bbt_app_sources bbt SOURCES)
    list(FILTER bbt_app_sources EXCLUDE REGEX "(^|/)windowed_app_main_sdl\\.cpp$")
    set_property(TARGET bbt PROPERTY SOURCES "${bbt_app_sources}")
    target_sources(bbt PRIVATE android/app/src/main/cpp/bbt_entry.cpp)
endif()
if(ANDROID AND TARGET bbt_recomp)
    # Igual que Carbon: el registro opcional de funciones no se usa y tarda en compilarse.
    get_target_property(bbt_recomp_sources bbt_recomp SOURCES)
    list(FILTER bbt_recomp_sources EXCLUDE REGEX "(^|/)bbt_register\\.cpp$")
    set_property(TARGET bbt_recomp PROPERTY SOURCES "${bbt_recomp_sources}")
endif()
foreach(ui_dependency imgui renderdoc)
    if(TARGET ${ui_dependency})
        target_link_libraries(bbt PRIVATE ${ui_dependency})
    endif()
endforeach()

# Renderizador nativo: necesita funciones internas del plugin de la GPU (traductor de shaders, RegisterFile,
# draw_util...). El plugin se compila con los símbolos ocultos; en esta rama, con visibilidad normal.
if(BBT_NATIVE_RENDERER AND TARGET rexgpu-xenos)
    set_target_properties(rexgpu-xenos PROPERTIES CXX_VISIBILITY_PRESET default VISIBILITY_INLINES_HIDDEN OFF)
    target_link_libraries(bbt PRIVATE rexgpu-xenos)
endif()
