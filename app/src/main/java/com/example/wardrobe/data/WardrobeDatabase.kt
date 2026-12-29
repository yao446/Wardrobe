package com.example.wardrobe.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(entities = [WardrobeRow::class, EntryRow::class, PreferencesRow::class], version = 1, exportSchema = true)
@TypeConverters(WardrobeJson::class)
internal abstract class WardrobeDatabase : RoomDatabase() {
    abstract fun wardrobeDao(): WardrobeDao

    companion object {
        fun open(context: Context, name: String = "wardrobe.db"): WardrobeDatabase =
            Room.databaseBuilder(context.applicationContext, WardrobeDatabase::class.java, name).build()
    }
}
