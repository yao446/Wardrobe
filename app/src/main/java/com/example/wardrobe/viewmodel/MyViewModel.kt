package com.example.wardrobe.viewmodel

import android.app.Application
import androidx.lifecycle.LiveData
import androidx.lifecycle.MediatorLiveData
import androidx.lifecycle.MutableLiveData
import com.example.wardrobe.data.AppExecutors
import com.example.wardrobe.data.DataViewModel
import com.example.wardrobe.data.Event
import com.example.wardrobe.data.LatestTask
import com.example.wardrobe.data.ProfileStore
import com.example.wardrobe.data.WardrobeStore
import com.example.wardrobe.domain.PurchaseGroups
import com.example.wardrobe.model.WardrobeItem
import com.example.wardrobe.model.WardrobeState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random

class MyViewModel(application: Application) : DataViewModel(application) {
    data class Draft(val id: String, val name: String, val description: String, internal val original: WardrobeItem? = null)
    data class Entry(val id: String, val name: String, val photo: String?, val detail: String)
    data class Page(val nickname: String, val hidden: Boolean, val wardrobeCount: Int,
        val itemCount: Int, val owned: Int, val statuses: Map<String, Int>, val drafts: List<Draft>,
        val todos: Map<String, List<Entry>> = emptyMap(), val shops: Map<String, List<Entry>> = emptyMap(),
        internal val photos: List<Entry> = emptyList(), internal val start: Int = 0) {
        val gallery = List(minOf(3, photos.size)) { photos[(start + it) % photos.size] }
        val canShuffle = photos.size > gallery.size
        internal fun nextStart(current: Int) = if (canShuffle) (current + gallery.size) % photos.size else 0
    }
    data class Notice(val error: String? = null, val nicknameSaved: Boolean = false)

    private val task = LatestTask<Page>()
    private val mutablePage = MediatorLiveData<Page>()
    val page: LiveData<Page> = mutablePage
    private val mutableNotices = MutableLiveData<Event<Notice>>()
    val notices: LiveData<Event<Notice>> = mutableNotices
    private val profileStore = ProfileStore(application)
    private val mutableProfile = MutableLiveData<ProfileStore.Details>()
    internal val profile: LiveData<ProfileStore.Details> = mutableProfile
    private val saving = MutableLiveData(false)
    internal val savingProfile: LiveData<Boolean> = saving
    private val gallerySeed = Random.nextInt()
    private var galleryStart = 0
    private var refreshing = false

    init {
        AppExecutors.storage.execute {
            val result = runCatching { profileStore.load() }
            AppExecutors.main.execute {
                mutableProfile.value = result.getOrDefault(ProfileStore.Details())
                if (result.isFailure) mutableNotices.value = Event(Notice("头像或签名读取失败，可重新编辑资料"))
            }
        }
        mutablePage.addSource(updates) { snapshot ->
            refreshing = true
            task.submit({ overview(snapshot, gallerySeed) }) {
                if (updates.value === snapshot) {
                    refreshing = false
                    if (!it.canShuffle) galleryStart = 0
                    mutablePage.value = if (galleryStart == 0) it else it.copy(start = galleryStart)
                }
            }
        }
    }

    fun shuffle() {
        val current = page.value ?: return
        if (!current.canShuffle) return
        // Apply clicks during a refresh to the incoming page, without republishing stale data.
        galleryStart = current.nextStart(galleryStart)
        if (!refreshing) mutablePage.value = current.copy(start = galleryStart)
    }

    fun setHidden(hidden: Boolean) = save("设置保存失败") { updatePreferences(hideAmounts = hidden) }

    fun deleteDraft(id: String) = deleteDraft(id, page.value)

    internal fun deleteDraft(id: String, shown: Page?) = save("删除失败") {
        val expected = shown?.drafts?.firstOrNull { it.id == id }?.original
        deleteDraft(requireNotNull(expected) { "草稿已变化，请重新确认" })
    }

    fun rename(name: String) = saveProfile(name, null)

    internal fun saveProfile(name: String, details: ProfileStore.Details?) {
        if (saving.value == true) return
        val nickname = name.trim()
        if (nickname.isEmpty()) {
            mutableNotices.value = Event(Notice("请输入昵称"))
            return
        }
        val changed = details?.copy(signature = signatureText(details.signature))?.takeIf { it != profile.value }
        saving.value = true
        save("资料保存失败", nickname = true, details = changed) {
            if (changed == null) updatePreferences(nickname = nickname)
            else profileStore.save(changed) {
                if (state.nickname != nickname) updatePreferences(nickname = nickname)
            }
        }
    }

    private fun save(failure: String, nickname: Boolean = false, details: ProfileStore.Details? = null,
        action: WardrobeStore.() -> Unit) {
        write(action) { result ->
            if (nickname) saving.value = false
            if (result.isSuccess && details != null) mutableProfile.value = details
            val error = result.exceptionOrNull()
            if (error != null) mutableNotices.value = Event(Notice("$failure：${error.message ?: "请重试"}"))
            else if (nickname) mutableNotices.value = Event(Notice(nicknameSaved = true))
        }
    }

    override fun onCleared() { task.cancel(); super.onCleared() }

    internal companion object {
        const val DEFAULT_NICKNAME = "我的衣橱"
        fun nicknameText(value: String) = value.trim().ifEmpty { DEFAULT_NICKNAME }
        fun signatureText(value: String) = value.trim().ifEmpty { ProfileStore.DEFAULT_SIGNATURE }

        fun overview(snapshot: WardrobeState, seed: Int): Page {
            val names = snapshot.wardrobes.associate { it.id to it.name }
            val todos = listOf("待入定", "待发货", "待收货", "待补尾款").associateWith { mutableListOf<Entry>() }
            val shops = linkedMapOf<String, MutableList<Entry>>()
            val photos = mutableListOf<Entry>()
            var owned = 0
            var items = 0
            snapshot.items.forEach { item ->
                val status = PurchaseGroups.effectiveStatus(item)
                val entry = item.entry(names[item.wardrobeId].orEmpty())
                // Match each purchase group before applying the whole-item exclusion for totals.
                todos.forEach { (key, rows) ->
                    if (PurchaseGroups.matchesStatus(item, key)) rows.add(entry)
                }
                if (status == "已取消" || status == "取消") return@forEach
                items++
                if (status == "已拥有") {
                    owned++
                    if (entry.photo != null) photos.add(entry)
                }
                val shop = item.shop.trim()
                if (shop.isNotEmpty()) shops.getOrPut(shop) { mutableListOf() }.add(entry)
            }
            val format = SimpleDateFormat("M月d日", Locale.CHINA)
            val drafts = snapshot.drafts.sortedByDescending { it.createdAt }.map { draft ->
                val wardrobe = names[draft.wardrobeId] ?: "尚未选择衣柜"
                Draft(draft.id, draft.name.ifBlank { "未命名收藏" },
                    "${draft.category} · $wardrobe · ${format.format(Date(draft.createdAt))}", draft)
            }
            val sortedShops = shops.entries.sortedByDescending { it.value.size }.associate { it.toPair() }
            // Use one order per ViewModel so changing nickname or visibility keeps the same photos.
            photos.shuffle(Random(seed))
            return Page(snapshot.nickname, snapshot.hideAmounts, names.size, items, owned,
                todos.mapValues { it.value.size }, drafts, todos, sortedShops, photos)
        }

        private fun WardrobeItem.entry(wardrobe: String): Entry {
            val sizes = if (splitSizing && parts.isNotEmpty()) {
                parts.mapNotNull { part ->
                    val size = effectivePartSize(part).trim()
                    if (size.isBlank()) null else "${part.name.trim()} $size".trim()
                }.joinToString(" · ")
            } else size.trim()
            val detail = listOf(wardrobe.trim(), sizes).filter { it.isNotEmpty() }.joinToString(" · ")
            return Entry(id, name.ifBlank { "未命名收藏" }, photos.firstOrNull { it.isNotBlank() }, detail)
        }
    }
}
