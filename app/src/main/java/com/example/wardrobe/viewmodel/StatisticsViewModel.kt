package com.example.wardrobe.viewmodel

import android.app.Application
import androidx.lifecycle.LiveData
import androidx.lifecycle.MediatorLiveData
import androidx.lifecycle.MutableLiveData
import com.example.wardrobe.data.DataViewModel
import com.example.wardrobe.data.Event
import com.example.wardrobe.data.LatestTask
import com.example.wardrobe.domain.PaymentCalculator
import com.example.wardrobe.domain.StatisticsCalculator
import com.example.wardrobe.domain.StatisticsRanking
import com.example.wardrobe.domain.StatisticsSummary
import com.example.wardrobe.model.WardrobeState
import java.math.BigInteger

class StatisticsViewModel(application: Application) : DataViewModel(application) {
    data class TopItem(val name: String, val wardrobe: String, val price: String)
    data class Ranking(val row: StatisticsRanking, val progress: Int)
    data class Page(val source: WardrobeState, val summary: StatisticsSummary,
        val types: List<Ranking>, val wardrobes: List<Ranking>, val top: List<TopItem>)

    private val task = LatestTask<Page>()
    private val mutablePage = MediatorLiveData<Page>()
    val page: LiveData<Page> = mutablePage
    private val mutableResult = MutableLiveData<Event<Result<Unit>>>()
    val result: LiveData<Event<Result<Unit>>> = mutableResult
    private var saving = false

    init {
        mutablePage.addSource(updates) { snapshot ->
            val previous = mutablePage.value
            task.submit({
                // A visibility change does not affect ranks, sums or prices.
                if (previous != null && previous.source.items == snapshot.items &&
                    previous.source.wardrobes == snapshot.wardrobes) previous.copy(source = snapshot)
                else build(snapshot)
            }) { if (updates.value === snapshot) mutablePage.value = it }
        }
    }

    private fun build(snapshot: WardrobeState): Page {
        val summary = StatisticsCalculator.build(snapshot)
        val names = snapshot.wardrobes.associate { it.id to it.name }
        val top = summary.top.map { item ->
            TopItem(item.name, names[item.wardrobeId].orEmpty(), PaymentCalculator.format(PaymentCalculator.goodsPrice(item)))
        }
        return Page(snapshot, summary, ranking(summary.types), ranking(summary.wardrobes), top)
    }

    private fun ranking(rows: List<StatisticsRanking>): List<Ranking> {
        val largest = rows.maxOfOrNull { it.amount.knownCents } ?: return emptyList()
        return rows.map { entry ->
            val progress = if (largest.signum() <= 0) 0 else entry.amount.knownCents.max(BigInteger.ZERO)
                .multiply(BigInteger.valueOf(1000)).divide(largest).toInt().coerceIn(0, 1000)
            Ranking(entry, progress)
        }
    }

    fun toggleAmounts() {
        if (saving || page.value == null) return
        saving = true
        write({ updatePreferences(hideAmounts = !this.state.hideAmounts) }) {
            saving = false
            mutableResult.value = Event(it)
        }
    }

    override fun onCleared() { task.cancel(); super.onCleared() }
}
