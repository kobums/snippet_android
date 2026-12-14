package com.gowoobro.snippet.core.di

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider

/**
 * ViewModel 하나를 만드는 Factory (Hilt 없이 [AppContainer]를 수동 주입할 때 쓴다).
 *
 * 각 ViewModel의 `companion object { fun factory(container) = viewModelFactoryOf { ... } }`에서 부른다.
 */
fun <VM : ViewModel> viewModelFactoryOf(build: () -> VM): ViewModelProvider.Factory =
    object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = build() as T
    }
