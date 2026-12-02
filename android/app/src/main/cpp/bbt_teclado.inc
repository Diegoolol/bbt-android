#if defined(__ANDROID__)
  // BBT: en Android, diálogo nativo con el teclado del teléfono. La ventana de ImGui del runtime
  // solo responde a teclado y ratón, y con los controles táctiles no se podía aceptar ni cancelar
  // (por ejemplo, al poner nombre a un nivel en el creador de niveles).
  if (true) {
    auto run = [default_text, title, description, buffer, buffer_length]() -> X_RESULT {
      auto leer = [](const auto& m) -> std::string {
        return m ? rex::string::to_utf8(rex::memory::load_and_swap<std::u16string>(
                       REX_KERNEL_MEMORY()->TranslateVirtual(m.guest_address())))
                 : std::string();
      };
      const std::string titulo = leer(title), desc = leer(description), propuesto = leer(default_text);
      std::string resultado = propuesto;
      bool cancelado = false;
      JNIEnv* env = static_cast<JNIEnv*>(SDL_GetAndroidJNIEnv());
      jobject act = static_cast<jobject>(SDL_GetAndroidActivity());
      if (env && act) {
        jclass cls = env->GetObjectClass(act);
        jmethodID mostrar = env->GetMethodID(
            cls, "showKeyboard", "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;I)V");
        jmethodID consultar = env->GetMethodID(cls, "pollKeyboard", "()Ljava/lang/String;");
        if (mostrar && consultar) {
          jstring jt = env->NewStringUTF(titulo.c_str());
          jstring jd = env->NewStringUTF(desc.c_str());
          jstring jp = env->NewStringUTF(propuesto.c_str());
          env->CallVoidMethod(act, mostrar, jt, jd, jp, jint(buffer_length > 0 ? buffer_length - 1 : 0));
          env->DeleteLocalRef(jt);
          env->DeleteLocalRef(jd);
          env->DeleteLocalRef(jp);
          // Esperar la respuesta: "1texto" si se acepta, "0" si se cancela.
          for (;;) {
            std::this_thread::sleep_for(std::chrono::milliseconds(50));
            jstring r = static_cast<jstring>(env->CallObjectMethod(act, consultar));
            if (env->ExceptionCheck()) {
              env->ExceptionClear();
              break;
            }
            if (!r) continue;
            const char* c = env->GetStringUTFChars(r, nullptr);
            const std::string respuesta = c ? c : "";
            if (c) env->ReleaseStringUTFChars(r, c);
            env->DeleteLocalRef(r);
            cancelado = respuesta.empty() || respuesta[0] != '1';
            resultado = respuesta.size() > 1 ? respuesta.substr(1) : std::string();
            break;
          }
        }
        if (env->ExceptionCheck()) env->ExceptionClear();
        env->DeleteLocalRef(cls);
        env->DeleteLocalRef(act);
      }
      if (cancelado) return X_ERROR_CANCELLED;
      rex::string::copy_and_swap_truncating(buffer, rex::string::to_utf16(resultado), buffer_length);
      return X_ERROR_SUCCESS;
    };
    result = xeXamDispatchHeadless(run, overlapped.guest_address());
  } else
#endif
