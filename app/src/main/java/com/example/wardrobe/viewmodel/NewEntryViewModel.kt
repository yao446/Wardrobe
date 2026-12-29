package com.example.wardrobe.viewmodel

import android.app.Application
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.example.wardrobe.data.DataViewModel
import com.example.wardrobe.data.Event
import com.example.wardrobe.data.LatestTask
import com.example.wardrobe.model.Wardrobe
import com.example.wardrobe.model.WardrobeState

class NewEntryViewModel(application: Application) : DataViewModel(application) {
    class Options(snapshot: WardrobeState) {
        val rows = snapshot.wardrobes.sortedBy { it.order }
        val byId = rows.associateBy { it.id }
        val keys = rows.map { it.id to it.name }
        val selected = snapshot.selectedWardrobeId
    }

    private val task = LatestTask<Options>()
    private val entries = MutableLiveData<Options>()
    val options: LiveData<Options> = entries
    private val results = MutableLiveData<Event<Result<String>>>()
    val result: LiveData<Event<Result<String>>> = results
    var saving = false
        private set

    fun prepare(snapshot: WardrobeState) {
        if (!saving) task.submit({ Options(snapshot) }) { entries.value = it }
    }

    fun save(editId: String?, newId: String, title: String, description: String, category: String) {
        if (saving) return
        saving = true
        task.cancel()
        write({
            val rows = state.wardrobes
            val base = if (editId == null) Wardrobe(id = newId, order = (rows.maxOfOrNull { it.order } ?: -1) + 1)
                else requireNotNull(rows.find { it.id == editId }) { "这间衣柜已不存在，请关闭后重新选择" }
            saveWardrobe(base.copy(name = title, description = description, category = category))
            base.id
        }) { result ->
            val snapshot = state
            task.submit({ Options(snapshot) }) {
                saving = false
                entries.value = it
                results.value = Event(result)
                if (state !== snapshot) prepare(state)
            }
        }
    }

    override fun onCleared() {
        task.cancel()
        super.onCleared()
    }
}
