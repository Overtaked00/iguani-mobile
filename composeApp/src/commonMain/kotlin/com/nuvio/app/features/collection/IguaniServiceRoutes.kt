package com.nuvio.app.features.collection

/**
 * iGuani: true when this folder opens as the streaming-service page (svc-* folder in a non-tabbed
 * collection). That page draws its own back button and logo, so the iOS shell hides its navigation bar
 * for it on every width (ContentView.swift). Mirrors the check in FolderDetailScreen.
 */
fun iguaniIsServiceFolder(collectionId: String, folderId: String, title: String): Boolean {
    val collection = CollectionRepository.getCollection(collectionId) ?: return false
    if (collection.folderViewMode == FolderViewMode.TABBED_GRID) return false
    val folder = collection.folders.firstOrNull { it.id == folderId }
    return serviceIdFor(folderId, folder?.title ?: title) != null
}
