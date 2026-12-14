package com.cogsack.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.cogsack.app.core.security.ApiKeyStore
import com.cogsack.app.tools.web.SearchProviderFactory
import com.cogsack.app.tools.web.SearchOutcome
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * ViewModel for Settings screen: manages API key storage and testing.
 * Keys are never logged or included in error messages.
 */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val apiKeyStore: ApiKeyStore,
    private val searchFactory: SearchProviderFactory
) : ViewModel() {

    companion object {
        const val PROVIDER_TAVILY = "tavily"
    }

    private val _uiState = MutableStateFlow(UiState())
    val uiState: kotlinx.coroutines.flow.StateFlow<UiState> = _uiState.asStateFlow()

    init {
        loadKeys()
    }

    private fun loadKeys() {
        viewModelScope.launch {
            val tavilyKey = apiKeyStore.getKey(PROVIDER_TAVILY)
            _uiState.value = _uiState.value.copy(tavilyKey = tavilyKey)
        }
    }

    fun saveKey(provider: String, key: String) {
        viewModelScope.launch {
            apiKeyStore.putKey(provider, key)
            _uiState.value = _uiState.value.copy(tavilyKey = key, tavilyTestResult = null)
        }
    }

    fun removeKey(provider: String) {
        viewModelScope.launch {
            apiKeyStore.removeKey(provider)
            _uiState.value = _uiState.value.copy(tavilyKey = null, tavilyTestResult = null)
        }
    }

    fun testKey(provider: String) {
        _uiState.value = _uiState.value.copy(testingProvider = provider, tavilyTestResult = "Testing…")
        viewModelScope.launch {
            try {
                val result = searchFactory.search("test query", 1)
                val message = if (result.hits.isNotEmpty()) {
                    "✓ Key valid — search works"
                } else if (result.failure != null) {
                    "✗ Test failed: ${result.failure?.toString() ?: result.notice ?: "unknown error"}"
                } else {
                    "✗ Test failed: ${result.notice ?: "unknown error"}"
                }
                _uiState.value = _uiState.value.copy(testingProvider = null, tavilyTestResult = message)
            } catch (e: Exception) {
                // Never log the key or include it in error messages
                _uiState.value = _uiState.value.copy(testingProvider = null, tavilyTestResult = "✗ Test error: ${e.message ?: "unknown"}")
            }
        }
    }

    data class UiState(
        val tavilyKey: String? = null,
        val testingProvider: String? = null,
        val tavilyTestResult: String? = null
    )
}