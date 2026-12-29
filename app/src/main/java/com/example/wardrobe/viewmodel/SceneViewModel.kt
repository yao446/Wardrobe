package com.example.wardrobe.viewmodel

import android.app.Application
import androidx.lifecycle.LiveData
import androidx.lifecycle.MediatorLiveData
import com.example.wardrobe.data.DataViewModel
import com.example.wardrobe.data.LatestTask
import com.example.wardrobe.domain.SceneRules
import com.example.wardrobe.domain.SceneRules.Zone

internal class SceneViewModel(application: Application) : DataViewModel(application) {
    private val task = LatestTask<SceneRules.Page>()
    private val mutablePage = MediatorLiveData<SceneRules.Page>()
    val page: LiveData<SceneRules.Page> = mutablePage

    private var mainId: String? = null
    private var selected = emptyMap<Zone, String>()
    val overrides: Map<Zone, String> get() = selected
    private var initialized = false

    init {
        mutablePage.addSource(updates) { refresh() }
    }

    fun restore(mainId: String?, overrides: Map<Zone, String>) {
        // A retained ViewModel may have a more recent, still pending selection than the saved view.
        if (initialized) return
        initialized = true
        this.mainId = mainId
        selected = overrides - Zone.RAIL
        if (mutablePage.hasActiveObservers()) refresh()
    }

    fun selectMain(id: String) {
        if (mainId == id) return
        initialized = true
        mainId = id
        refresh()
    }

    fun selectSource(zone: Zone, id: String?) {
        if (zone == Zone.RAIL || selected[zone] == id) return
        initialized = true
        selected = if (id == null) selected - zone else selected + (zone to id)
        refresh()
    }

    private fun refresh() {
        val snapshot = updates.value ?: return
        val requested = mainId
        val sources = selected
        task.submit({ SceneRules.build(snapshot, requested, sources) }) { result ->
            if (updates.value !== snapshot) return@submit
            mainId = result.mainId
            // Keep explicit choices even when a zone currently uses the same wardrobe as the rail.
            selected = sources.filter { (zone, id) -> result.sources[zone] == id }
            mutablePage.value = result
        }
    }

    override fun onCleared() { task.cancel(); super.onCleared() }
}
