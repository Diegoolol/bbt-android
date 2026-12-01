  // BBT: en Android (bionic), abrir en modo "a+b" deja la posición al final del archivo, así que la
  // cabecera no se leía: la caché se daba por inválida, no se cargaba y se vaciaba en cada arranque.
  rex::filesystem::Seek(pipeline_storage_file_, 0, SEEK_SET);
