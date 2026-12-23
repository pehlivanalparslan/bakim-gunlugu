package org.bakimgunlugu.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.bakimgunlugu.core.DayView
import org.bakimgunlugu.core.fetchDay

sealed interface DayState {
    data object Loading : DayState
    data object Failed : DayState
    data class Loaded(val view: DayView) : DayState
}

class DayViewModel : ViewModel() {
    var state by mutableStateOf<DayState>(DayState.Loading)
        private set
    private var requested = "today"
    private var job: Job? = null

    init { load("today") }

    /** Yeni gün istenince eski veri hemen kaldırılır; yanlış tarih altında görünmez. */
    fun load(day: String) {
        requested = day
        job?.cancel()
        state = DayState.Loading
        job = viewModelScope.launch {
            state = try {
                val view = withContext(Dispatchers.IO) { fetchDay(BuildConfig.API_URL, day) }
                DayState.Loaded(view)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DayState.Failed
            }
        }
    }

    fun retry() = load(requested)
}
