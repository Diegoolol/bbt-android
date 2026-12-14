#if defined(__ANDROID__)
// BBT: aviso nativo de Android en lugar del diálogo del runtime (que ralentiza la presentación).
if (REXCVAR_GET(bbt_achievement_toast) && REXCVAR_GET(bbt_achievement_native) &&
    bbt_toast::ShowAndroid(copia.achievement.label, copia.achievement.gamerscore, copia.achievement.image_id)) {
  return;
}
#endif
