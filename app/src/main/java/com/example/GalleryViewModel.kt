package com.example

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.di.CineProContainer
import com.example.gallery.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

data class GalleryUiState(
    val isLoading: Boolean = true,
    val allItems: List<MediaGalleryItem> = emptyList(),
    val filter: MediaFilter = MediaFilter.ALL,
    val sortOrder: MediaSortOrder = MediaSortOrder.DATE_DESC,
    val searchQuery: String = "",
    val selectedDetail: MediaDetailedInfo? = null,
    val totalStorageUsedBytes: Long = 0L
) {
    val visibleItems: List<MediaGalleryItem>
        get() {
            val filtered = allItems.filter { item ->
                val matchesType = when (filter) {
                    MediaFilter.ALL -> true
                    MediaFilter.PHOTOS -> item.type == MediaItemType.PHOTO
                    MediaFilter.VIDEOS -> item.type == MediaItemType.VIDEO
                    MediaFilter.RAW -> item.type == MediaItemType.RAW_DNG
                    MediaFilter.AUDIO -> item.type == MediaItemType.AUDIO
                    MediaFilter.FAVORITES -> item.isFavorite
                }
                val matchesSearch = searchQuery.isBlank() ||
                    item.displayName.contains(searchQuery, ignoreCase = true)
                matchesType && matchesSearch
            }
            return when (sortOrder) {
                MediaSortOrder.DATE_DESC -> filtered.sortedByDescending { it.dateAddedSec }
                MediaSortOrder.DATE_ASC -> filtered.sortedBy { it.dateAddedSec }
                MediaSortOrder.SIZE_DESC -> filtered.sortedByDescending { it.sizeBytes }
                MediaSortOrder.NAME_ASC -> filtered.sortedBy { it.displayName.lowercase() }
            }
        }
}

class GalleryViewModel(application: Application) : AndroidViewModel(application) {
    private val container: CineProContainer = (application as CineProApplication).container

    private val _uiState = MutableStateFlow(GalleryUiState())
    val uiState: StateFlow<GalleryUiState> = _uiState.asStateFlow()

    private var favoriteUris: Set<String> = emptySet()

    init {
        viewModelScope.launch {
            container.database.metadataDao().observeFavoriteUris().collect { favs ->
                favoriteUris = favs.toSet()
                refreshMedia()
            }
        }
    }

    fun refreshMedia() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val items = container.galleryRepository.loadCineProMedia(favoriteUris)
            _uiState.update {
                it.copy(
                    isLoading = false,
                    allItems = items,
                    totalStorageUsedBytes = items.sumOf { m -> m.sizeBytes }
                )
            }
        }
    }

    fun setFilter(filter: MediaFilter) {
        _uiState.update { it.copy(filter = filter) }
    }

    fun setSortOrder(order: MediaSortOrder) {
        _uiState.update { it.copy(sortOrder = order) }
    }

    fun setSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun openDetail(item: MediaGalleryItem) {
        viewModelScope.launch {
            val info = container.galleryRepository.inspectDetailedMetadata(item)
            _uiState.update { it.copy(selectedDetail = info) }
        }
    }

    fun closeDetail() {
        _uiState.update { it.copy(selectedDetail = null) }
    }

    fun toggleFavorite(item: MediaGalleryItem) {
        viewModelScope.launch {
            container.galleryRepository.toggleFavorite(item)
        }
    }

    fun renameItem(item: MediaGalleryItem, newName: String) {
        viewModelScope.launch {
            if (container.galleryRepository.renameMedia(item, newName)) {
                refreshMedia()
            }
        }
    }

    fun deleteItem(item: MediaGalleryItem) {
        viewModelScope.launch {
            if (container.galleryRepository.deleteMedia(item)) {
                if (_uiState.value.selectedDetail?.item?.id == item.id) {
                    closeDetail()
                }
                refreshMedia()
            }
        }
    }

    suspend fun exportToUri(item: MediaGalleryItem, destUri: Uri): Boolean {
        return container.galleryRepository.exportMediaToUri(item.uri, destUri)
    }
}
