package eu.kanade.tachiyomi.ui.download

import android.view.View
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import eu.davidea.viewholders.FlexibleViewHolder
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.data.download.model.Download
import eu.kanade.tachiyomi.databinding.DownloadItemBinding
import eu.kanade.tachiyomi.util.view.popupMenu

/**
 * Class used to hold the data of a download.
 * All the elements from the layout file "download_item" are available in this class.
 *
 * @param view the inflated view for this holder.
 * @constructor creates a new download holder.
 */
class DownloadHolder(private val view: View, val adapter: DownloadAdapter) :
    FlexibleViewHolder(view, adapter) {

    private val binding = DownloadItemBinding.bind(view)

    init {
        setDragHandleView(binding.reorder)
        binding.menu.setOnClickListener { it.post { showPopupMenu(it) } }
    }

    private lateinit var download: Download

    /**
     * Binds this holder with the given category.
     *
     * @param download the download to bind.
     */
    fun bind(download: Download) {
        this.download = download
        // Update the chapter name.
        binding.chapterTitle.text = download.episode.name

        // Update the manga title
        binding.mangaFullTitle.text = download.anime.title

        // Update the progress bar and the number of downloaded pages
        val video = download.video
        if (video == null) {
            binding.downloadProgress.progress = 0
            binding.downloadProgress.max = 1
            binding.downloadProgressText.text = ""
            // ANZ -->
            binding.granularProgress.visibility = View.GONE
            // ANZ <--
        } else {
            binding.downloadProgress.max = 100
            notifyProgress()
            notifyDownloadedPages()
        }
    }

    /**
     * Updates the progress bar of the download.
     */
    fun notifyProgress() {
        if (binding.downloadProgress.max == 1) {
            binding.downloadProgress.max = 100
        }
        // ANZ -->
        val isDash = download.engineType?.contains("DASH") == true // ANZ
        val showGranular = !isDash &&
            (
                (download.engineType == "HLS" && download.totalSegments > 1) ||
                    (download.activeThreads > 1)
                )
        binding.granularProgress.visibility = if (showGranular) View.VISIBLE else View.GONE
        if (showGranular) {
            binding.granularProgress.bind(download)
        }
        // ANZ <--

        if (download.progress == 0) {
            binding.downloadProgress.isIndeterminate = true
        } else {
            binding.downloadProgress.isIndeterminate = false
            binding.downloadProgress.setProgressCompat(download.progress, true)
        }
    }

    /**
     * Updates the text field of the number of downloaded pages.
     */
    fun notifyDownloadedPages() {
        val speed = download.speed
        val eta = download.eta
        val sizeInfo = download.downloadedSize
        val engine = download.engineType ?: "Normal"
        val isDash = engine.contains("DASH")
        val isHls = engine == "HLS"

        // 1DM+ Core Status Logic
        val statusText = buildString {
            when (download.status) {
                Download.State.MERGING -> {
                    // ANZ -->
                    val p = if (download.progress > 0) " (${download.progress}%)" else ""
                    append(if (isDash) "Processing adaptive streams..." else "Merging...").append(p)
                    // ANZ <--
                    append("\n")
                }
                Download.State.DECRYPTING -> {
                    // ANZ -->
                    val p = if (download.progress > 0) " (${download.progress}%)" else ""
                    append("Decrypting...").append(p)
                    // ANZ <--
                    append("\n")
                }
                Download.State.FINALIZING -> {
                    // ANZ -->
                    val p = if (download.progress > 0) " (${download.progress}%)" else ""
                    append("Finalizing...").append(p)
                    // ANZ <--
                    append("\n")
                }
                else -> {
                    // Line 1: Progress & Size
                    // ANZ -->
                    if (sizeInfo.isNotEmpty()) {
                        append(sizeInfo) // ANZ
                        if (download.progress > 0) {
                            append(" (").append(download.progress).append("%)")
                        }
                    } else if (download.progress > 0) {
                        append(download.progress).append("%")
                    } else {
                        append("0% • Starting...")
                    }
                    append("\n")
                    // ANZ <--
                }
            }

            // Line 2: Network Performance (Speed/ETA)
            // ANZ -->
            val isLocalStage = download.status == Download.State.MERGING ||
                download.status == Download.State.DECRYPTING ||
                download.status == Download.State.FINALIZING
            if (!isLocalStage && (speed.isNotEmpty() || eta.isNotEmpty())) {
                // ANZ <--
                if (speed.isNotEmpty()) append("Speed: ").append(speed)
                if (eta.isNotEmpty()) {
                    if (speed.isNotEmpty()) append(" • ")
                    append("ETA: ").append(eta)
                }
                append("\n")
            }

            // Line 3: Connection Intelligence
            // ANZ -->
            if (!isLocalStage) {
                append("Threads: ").append(download.activeThreads.coerceAtLeast(1)).append(" Active")
                if (download.totalSegments > 0) append(" • ")
            }
            if (download.totalSegments > 0) {
                append(if (isHls) "Segments: " else "Parts: ")
                append(download.downloadedSegments).append("/").append(download.totalSegments)
            }
            // ANZ <--

            // Line 4: Engine Identity
            append("\nEngine: ").append(
                when {
                    // ANZ -->
                    isDash -> "FFmpeg (Adaptive)"
                    // ANZ <--
                    isHls -> "HLS (Sequential Merge)"
                    else -> "Normal (Direct Multi-threaded)"
                },
            )
        }

        binding.downloadProgressText.text = statusText

        // Update Engine Icon & Visibility
        binding.engineIcon.visibility = View.VISIBLE
        when {
            isDash -> {
                binding.engineIcon.setImageResource(R.drawable.ic_video_chapter_20dp)
            }
            isHls -> {
                binding.engineIcon.setImageResource(R.drawable.ic_video_chapter_20dp)
            }
            engine == "Torrent" -> {
                binding.engineIcon.setImageResource(R.drawable.ic_sync_24dp)
            }
            engine == "Normal" -> {
                binding.engineIcon.setImageResource(R.drawable.ic_download_item_24dp)
            }
            else -> {
                binding.engineIcon.visibility = View.GONE
            }
        }
    }

    override fun onItemReleased(position: Int) {
        super.onItemReleased(position)
        adapter.downloadItemListener.onItemReleased(position)
        binding.container.isDragged = false
    }

    override fun onActionStateChanged(position: Int, actionState: Int) {
        super.onActionStateChanged(position, actionState)
        if (actionState == ItemTouchHelper.ACTION_STATE_DRAG) {
            binding.container.isDragged = true
        }
    }

    private fun showPopupMenu(view: View) {
        // ANZ -->
        val initialPos = bindingAdapterPosition
        if (initialPos == RecyclerView.NO_POSITION) return
        view.popupMenu(
            menuRes = R.menu.download_single,
            initMenu = {
                val pos = bindingAdapterPosition
                val header = if (pos != RecyclerView.NO_POSITION) {
                    (adapter.getItem(pos) as? DownloadItem)?.header
                } else {
                    null
                }
                findItem(R.id.move_to_top).isVisible = pos > 1
                findItem(R.id.move_to_bottom).isVisible =
                    pos != RecyclerView.NO_POSITION &&
                    pos != adapter.itemCount - 1
                findItem(R.id.move_to_top_series).isVisible =
                    header != null &&
                    adapter.headerItems.firstOrNull() != header
                findItem(R.id.move_to_bottom_series).isVisible =
                    header != null &&
                    adapter.headerItems.lastOrNull() != header
            },
            onMenuItemClick = {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) {
                    adapter.downloadItemListener.onMenuItemClick(pos, this)
                }
            },
        )
        // ANZ <--
    }
}
