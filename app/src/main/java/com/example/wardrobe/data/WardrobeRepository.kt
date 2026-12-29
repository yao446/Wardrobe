package com.example.wardrobe.data

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.example.wardrobe.model.WardrobeState

// One store per process. The serial storage queue owns the database and the legacy import.
class WardrobeRepository internal constructor(context: Context,
    private val databaseFactory: (Context) -> WardrobeDatabase = { WardrobeDatabase.open(it) }
) {
    private val snapshots = MutableLiveData<WardrobeState>()
    val updates: LiveData<WardrobeState> = snapshots
    private val errors = MutableLiveData<Throwable?>()
    val loadError: LiveData<Throwable?> = errors
    private var store: WardrobeStore? = null

    init { open(context) }

    internal fun retryFailedOpen(context: Context) {
        if (errors.value == null) return
        errors.value = null
        open(context)
    }

    private fun open(context: Context) {
        AppExecutors.storage.execute {
            var database: WardrobeDatabase? = null
            try {
                database = databaseFactory(context)
                val opened = WardrobeStore(context, database)
                val initial = opened.state
                store = opened
                AppExecutors.main.execute { snapshots.value = initial }
            } catch (error: Exception) {
                runCatching { database?.close() }
                AppExecutors.main.execute { errors.value = error }
            }
        }
    }

    internal fun <T> write(action: WardrobeStore.() -> T, onResult: (Result<T>) -> Unit) {
        AppExecutors.storage.execute {
            try {
                val current = checkNotNull(store) { "衣柜数据尚未读取成功，无法保存" }
                val result = current.action()
                val published = current.state
                AppExecutors.main.execute {
                    snapshots.value = published
                    onResult(Result.success(result))
                }
            } catch (error: Exception) {
                AppExecutors.main.execute { onResult(Result.failure(error)) }
            }
        }
    }

    companion object {
        @Volatile private var shared: WardrobeRepository? = null
        fun get(context: Context): WardrobeRepository = shared ?: synchronized(this) {
            shared ?: WardrobeRepository(context.applicationContext).also { shared = it }
        }
    }
}

abstract class DataViewModel(application: Application) : AndroidViewModel(application) {
    protected val repository = WardrobeRepository.get(application)
    val updates: LiveData<WardrobeState> get() = repository.updates
    val state: WardrobeState get() = checkNotNull(updates.value) { "衣柜数据尚未就绪" }
    private var cleared = false

    protected fun <T> write(action: WardrobeStore.() -> T, onResult: (Result<T>) -> Unit) {
        repository.write(action) { result -> if (!cleared) onResult(result) }
    }

    override fun onCleared() {
        cleared = true
        super.onCleared()
    }
}

class Event<T>(private val value: T) {
    private var handled = false
    fun take(): T? {
        if (handled) return null
        handled = true
        return value
    }
}
