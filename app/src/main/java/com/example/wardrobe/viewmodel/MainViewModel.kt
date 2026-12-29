package com.example.wardrobe.viewmodel

import android.app.Application
import com.example.wardrobe.data.DataViewModel

class MainViewModel(application: Application) : DataViewModel(application) {
    enum class Target { BACK, WARDROBES, PLAN, MY, EDIT, RECOGNITION, SCENE }
    data class Destination(val target: Target, val wardrobeId: String? = null)

    var draftDestination: Destination? = null
    fun retryFailedOpen() = repository.retryFailedOpen(getApplication<Application>())
    val loadError get() = repository.loadError
    val selectedWardrobeId get() = updates.value?.selectedWardrobeId
    fun hasWardrobe(id: String) = updates.value?.wardrobes?.any { it.id == id } == true
}
