#pragma once
#include <rex/rex_app.h>
#include <rex/logging.h>

class BbtApp : public rex::ReXApp {
 public:
  using rex::ReXApp::ReXApp;

  static std::unique_ptr<rex::ui::WindowedApp> Create(rex::ui::WindowedAppContext& ctx) {
    return std::unique_ptr<BbtApp>(new BbtApp(ctx, "bbt", PPCImageConfig));
  }

  void OnPreSetup(rex::RuntimeConfig& config) override {
    // Primer APK: renderizador Xenos (emulación de la GPU). El nativo vendrá después.
    config.gpu_plugin = "xenos";
  }

#if REX_PLATFORM_ANDROID
  // En Android la configuración (p. ej. kernel.license_mask = 1) va en este archivo.
  void OnConfigurePaths(rex::PathConfig& paths) override {
    paths.config_path = paths.user_data_root / "bbt.toml";
  }
#endif
};
