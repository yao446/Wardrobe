package com.example.wardrobe.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Query
import androidx.room.Upsert

@Dao
internal interface WardrobeDao {
    @Query("SELECT * FROM preferences WHERE id = 1")
    fun preferences(): PreferencesRow?

    @Query("SELECT * FROM wardrobes ORDER BY position")
    fun wardrobes(): List<WardrobeRow>

    @Query("SELECT * FROM entries WHERE draft = :draft ORDER BY position")
    fun entries(draft: Boolean): List<EntryRow>

    @Upsert fun savePreferences(row: PreferencesRow)
    @Upsert fun saveWardrobes(rows: List<WardrobeRow>)
    @Upsert fun saveEntries(rows: List<EntryRow>)
    @Delete fun deleteWardrobes(rows: List<WardrobeRow>)
    @Delete fun deleteEntries(rows: List<EntryRow>)
}
