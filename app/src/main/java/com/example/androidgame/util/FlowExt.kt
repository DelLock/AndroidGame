package com.example.androidgame.util

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.transformLatest

@OptIn(ExperimentalCoroutinesApi::class)
fun <T> Flow<T>.debounceExceptFirst(timeoutMillis: Long): Flow<T> {
    val source = this
    return flow {
        var isFirst = true
        source.transformLatest<T, T> { value ->
            if (isFirst) {
                isFirst = false
            } else {
                delay(timeoutMillis)
            }
            emit(value)
        }.collect { emit(it) }
    }
}
