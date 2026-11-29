// BBT: programar la destrucción del diálogo de avisos cuando termine el último aviso en cola.
const int64_t bbt_now = bbt_toast::NowMs();
const int64_t bbt_end = std::max(bbt_toast::EndMs().load(), bbt_now) + bbt_toast::kToastMs;
bbt_toast::EndMs().store(bbt_end);
std::thread([this, bbt_end]() {
  std::this_thread::sleep_for(
      std::chrono::milliseconds(std::max<int64_t>(0, bbt_end - bbt_toast::NowMs()) + 500));
  if (shutting_down_.load(std::memory_order_acquire)) return;
  app_context().CallInUIThreadDeferred([this]() {
    if (bbt_toast::NowMs() >= bbt_toast::EndMs().load()) {
      achievement_notification_.reset();
      REXLOG_INFO("BBT: aviso de logros destruido; presentación normal restaurada");
    }
  });
}).detach();
