  // ===== BBT: carga de DXT por la CPU (solo texturas 2D simples) =====
  if (REXCVAR_GET(bbt_cpu_dxt) && !texture_key.scaled_resolve && !is_3d_tiling &&
      array_size == 1 && pipeline_float_convert == VK_NULL_HANDLE &&
      (load_shader == kLoadShaderIndexDXT1ToRGBA8 || load_shader == kLoadShaderIndexDXT3ToRGBA8 ||
       load_shader == kLoadShaderIndexDXT5ToRGBA8)) {
    static bool bbt_logged = false;
    if (!bbt_logged) {
      bbt_logged = true;
      REXGPU_INFO("BBT: descompresión DXT por CPU activa");
    }
    bbt_dxt::FreeCompleted(vma_allocator_, command_processor_.GetCompletedSubmission());

    VkBufferCreateInfo bbt_bci = {};
    bbt_bci.sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO;
    bbt_bci.size = host_buffer_size;
    bbt_bci.usage = VK_BUFFER_USAGE_TRANSFER_SRC_BIT;
    bbt_bci.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
    VmaAllocationCreateInfo bbt_aci = {};
    bbt_aci.usage = VMA_MEMORY_USAGE_AUTO;
    bbt_aci.flags =
        VMA_ALLOCATION_CREATE_HOST_ACCESS_SEQUENTIAL_WRITE_BIT | VMA_ALLOCATION_CREATE_MAPPED_BIT;
    VkBuffer bbt_staging = VK_NULL_HANDLE;
    VmaAllocation bbt_alloc = VK_NULL_HANDLE;
    VmaAllocationInfo bbt_info = {};
    if (vmaCreateBuffer(vma_allocator_, &bbt_bci, &bbt_aci, &bbt_staging, &bbt_alloc, &bbt_info) ==
            VK_SUCCESS &&
        bbt_info.pMappedData) {
      uint8_t* bbt_host = static_cast<uint8_t*>(bbt_info.pMappedData);
      std::memset(bbt_host, 0, size_t(host_buffer_size));
      const uint32_t bbt_bpb_log2 = bytes_per_block == 16 ? 4 : 3;
      const xenos::Endian bbt_endian = xenos::Endian(texture_key.endianness);

      for (uint32_t loop_level = loop_level_first; loop_level <= loop_level_last; ++loop_level) {
        bool is_base = loop_level == 0;
        uint32_t level = (level_packed == 0) ? 0 : loop_level;
        const texture_util::TextureGuestLayout::Level& lgl =
            is_base ? guest_layout.base : guest_layout.mips[level];
        uint32_t guest_start = (is_base ? texture_key.base_page : texture_key.mip_page) << 12;
        if (!is_base) guest_start += guest_layout.mip_offsets_bytes[level];
        uint32_t row_pitch = lgl.row_pitch_bytes;
        uint32_t pitch_blocks = row_pitch / bytes_per_block;
        uint32_t lw, lh;
        if (level == level_packed) {
          lw = lgl.x_extent_blocks * block_width;
          lh = lgl.y_extent_blocks * block_height;
        } else {
          lw = std::max(width >> level, UINT32_C(1));
          lh = std::max(height >> level, UINT32_C(1));
        }
        uint32_t bw = (lw + 3) / 4, bh = (lh + 3) / 4;
        const HostLayout& hl = is_base ? host_layout_base : host_layout_mips[level];
        uint32_t host_row_bytes = 4 * hl.x_pitch_blocks;  // RGBA8: un "bloque" = un píxel
        uint8_t* dst_level = bbt_host + hl.offset_bytes;

        // Filas de bloques [by_begin, by_end): se reparten entre varios hilos.
        auto bbt_rows = [&](uint32_t by_begin, uint32_t by_end) {
        for (uint32_t by = by_begin; by < by_end; ++by) {
          for (uint32_t bx = 0; bx < bw; ++bx) {
            uint32_t off = texture_key.tiled
                               ? uint32_t(texture_util::GetTiledOffset2D(
                                     int32_t(bx), int32_t(by), pitch_blocks, bbt_bpb_log2))
                               : by * row_pitch + bx * bytes_per_block;
            const uint8_t* src = static_cast<const uint8_t*>(
                (shared_memory().*bbt_shared_memory_fn())().TranslatePhysical(guest_start + off));
            uint8_t blk[16];
            for (uint32_t d = 0; d < bytes_per_block / 4; ++d) {
              uint32_t v;
              std::memcpy(&v, src + 4 * d, 4);
              v = xenos::GpuSwap(v, bbt_endian);
              std::memcpy(blk + 4 * d, &v, 4);
            }
            uint8_t px[16][4];
            if (load_shader == kLoadShaderIndexDXT1ToRGBA8) {
              bbt_dxt::DecodeColor(blk, false, px);
            } else {
              bbt_dxt::DecodeColor(blk + 8, true, px);
              if (load_shader == kLoadShaderIndexDXT3ToRGBA8) {
                bbt_dxt::AlphaExplicit(blk, px);
              } else {
                bbt_dxt::AlphaInterp(blk, px);
              }
            }
            for (uint32_t r = 0; r < 4; ++r) {
              uint32_t ty = by * 4 + r;
              if (ty >= hl.y_pitch_blocks) break;
              uint8_t* row = dst_level + size_t(ty) * host_row_bytes;
              for (uint32_t c = 0; c < 4; ++c) {
                uint32_t tx = bx * 4 + c;
                if (tx >= hl.x_pitch_blocks) break;
                std::memcpy(row + 4 * tx, px[r * 4 + c], 4);
              }
            }
          }
        }
        };
        const uint32_t bbt_threads =
            (bw * bh >= 4096) ? std::min(std::max(1u, std::thread::hardware_concurrency()), 6u) : 1u;
        if (bbt_threads <= 1) {
          bbt_rows(0, bh);
        } else {
          std::vector<std::thread> bbt_pool;
          const uint32_t chunk = (bh + bbt_threads - 1) / bbt_threads;
          for (uint32_t t = 1; t < bbt_threads; ++t) {
            uint32_t b0 = t * chunk, b1 = std::min(bh, b0 + chunk);
            if (b0 < b1) bbt_pool.emplace_back(bbt_rows, b0, b1);
          }
          bbt_rows(0, std::min(bh, chunk));
          for (std::thread& th : bbt_pool) th.join();
        }
      }
      vmaFlushAllocation(vma_allocator_, bbt_alloc, 0, VK_WHOLE_SIZE);
      bbt_dxt::Retire(bbt_staging, bbt_alloc, command_processor_.GetCurrentSubmission());

      // Copia a la imagen: igual que el runtime, pero desde nuestro buffer.
      DeferredCommandBuffer& bbt_cb = command_processor_.deferred_command_buffer();
      vulkan_texture.MarkAsUsed();
      VulkanTexture::Usage bbt_old_usage =
          vulkan_texture.SetUsage(VulkanTexture::Usage::kTransferDestination);
      if (bbt_old_usage != VulkanTexture::Usage::kTransferDestination) {
        VkPipelineStageFlags s_src, s_dst;
        VkAccessFlags a_src, a_dst;
        VkImageLayout l_old, l_new;
        GetTextureUsageMasks(bbt_old_usage, s_src, a_src, l_old);
        GetTextureUsageMasks(VulkanTexture::Usage::kTransferDestination, s_dst, a_dst, l_new);
        command_processor_.PushImageMemoryBarrier(vulkan_texture.image(),
                                                  ui::vulkan::util::InitializeSubresourceRange(),
                                                  s_src, s_dst, a_src, a_dst, l_old, l_new);
      }
      command_processor_.SubmitBarriers(true);
      VkBufferImageCopy* bbt_regions = bbt_cb.CmdCopyBufferToImageEmplace(
          bbt_staging, vulkan_texture.image(), VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
          level_last - level_first + 1);
      for (uint32_t level = level_first; level <= level_last; ++level) {
        VkBufferImageCopy& copy_region = bbt_regions[level - level_first];
        const HostLayout& level_host_layout =
            level != 0 ? host_layout_mips[std::min(level, level_packed)] : host_layout_base;
        copy_region.bufferOffset = level_host_layout.offset_bytes;
        if (level >= level_packed) {
          uint32_t ox, oy, oz;
          texture_util::GetPackedMipOffset(width, height, depth, guest_format, level, ox, oy, oz);
          ox *= block_width;
          oy *= block_height;
          copy_region.bufferOffset +=
              load_shader_info.bytes_per_host_block *
              (ox + level_host_layout.x_pitch_blocks *
                        (oy + level_host_layout.y_pitch_blocks * VkDeviceSize(oz)));
        }
        copy_region.bufferRowLength = level_host_layout.x_pitch_blocks;
        copy_region.bufferImageHeight = level_host_layout.y_pitch_blocks;
        copy_region.imageSubresource.aspectMask = VK_IMAGE_ASPECT_COLOR_BIT;
        copy_region.imageSubresource.mipLevel = level;
        copy_region.imageSubresource.baseArrayLayer = 0;
        copy_region.imageSubresource.layerCount = array_size;
        copy_region.imageOffset.x = 0;
        copy_region.imageOffset.y = 0;
        copy_region.imageOffset.z = 0;
        copy_region.imageExtent.width = std::max(width >> level, UINT32_C(1));
        copy_region.imageExtent.height = std::max(height >> level, UINT32_C(1));
        copy_region.imageExtent.depth = std::max(depth >> level, UINT32_C(1));
      }
      return true;
    }
    if (bbt_staging != VK_NULL_HANDLE) vmaDestroyBuffer(vma_allocator_, bbt_staging, bbt_alloc);
    // Si no se pudo crear el buffer, sigue el camino normal (GPU).
  }
  // ===== fin BBT =====

