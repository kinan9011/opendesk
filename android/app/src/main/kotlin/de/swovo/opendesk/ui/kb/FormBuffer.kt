package de.swovo.opendesk.ui.kb

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** What a form shows: the record it was made from until the person types, then what they typed. */
class FormBuffer<F> {
    private var edited by mutableStateOf<F?>(null)
    val touched: Boolean get() = edited != null
    fun current(seed: F): F = edited ?: seed
    fun edit(form: F) { edited = form }
    fun reset() { edited = null }
}
