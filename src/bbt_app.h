#pragma once
#include <rex/rex_app.h>
#include <rex/logging.h>
#if BBT_NATIVE_RENDERER
#include "native_nx/native_system.h"
#endif

class BbtApp : public rex::ReXApp {
 public:
  using rex::ReXApp::ReXApp;

  static std::unique_ptr<rex::ui::WindowedApp> Create(rex::ui::WindowedAppContext& ctx) {
    return std::unique_ptr<BbtApp>(new BbtApp(ctx, "bbt", PPCImageConfig));
  }

  void OnPreSetup(rex::RuntimeConfig& config) override {
#if BBT_NATIVE_RENDERER
    // Renderizador nativo experimental (de BattleBlockRecomp-NX), si está activado.
    if (battleblock::native::Enabled()) {
      REXLOG_INFO("BBT: renderizador nativo (experimental)");
      config.graphics = battleblock::native::CreateGraphicsSystem();
      return;
    }
#endif
    // Renderizador Xenos (emulación de la GPU de la Xbox 360).
    config.gpu_plugin = "xenos";
  }

#if REX_PLATFORM_ANDROID
  // En Android la configuración (p. ej. kernel.license_mask = 1) va en este archivo.
  void OnConfigurePaths(rex::PathConfig& paths) override {
    paths.config_path = paths.user_data_root / "bbt.toml";
  }
#endif
};
