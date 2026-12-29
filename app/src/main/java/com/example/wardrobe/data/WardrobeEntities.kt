package com.example.wardrobe.data

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.wardrobe.model.Wardrobe
import com.example.wardrobe.model.WardrobeItem
import com.example.wardrobe.model.WardrobeState

// List position and user-defined order are independent, including for imported records.
@Entity(tableName = "wardrobes", primaryKeys = ["id"])
internal data class WardrobeRow(@Embedded val wardrobe: Wardrobe, val position: Int)

// An edit draft and its published item are allowed to share the same id.
@Entity(tableName = "entries", primaryKeys = ["id", "draft"], indices = [Index("wardrobeId", "draft", "order")])
internal data class EntryRow(@Embedded val item: WardrobeItem, val draft: Boolean, val position: Int)

// This singleton also marks a completed import, even when all wardrobes have been removed.
@Entity(tableName = "preferences")
internal data class PreferencesRow(
    @PrimaryKey val id: Int = 1,
    val hideAmounts: Boolean,
    val columns: Int,
    val nickname: String,
    val selectedWardrobeId: String?,
    val revision: Long
)

internal fun WardrobeState.preferences(revision: Long) = PreferencesRow(hideAmounts = hideAmounts,
    columns = columns, nickname = nickname, selectedWardrobeId = selectedWardrobeId, revision = revision)
