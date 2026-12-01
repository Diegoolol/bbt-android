    // BBT: volcar al disco en cada vuelta lo que el hilo haya escrito en la caché de shaders.
    // En Android el proceso muere sin cerrar los archivos, y lo acumulado en memoria se perdía.
    if (shader_storage_file_) fflush(shader_storage_file_);
    if (pipeline_storage_file_) fflush(pipeline_storage_file_);
