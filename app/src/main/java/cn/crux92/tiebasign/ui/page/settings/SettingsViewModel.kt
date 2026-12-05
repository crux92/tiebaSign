package cn.crux92.tiebasign.ui.page.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.crux92.tiebasign.data.Prefs
import cn.crux92.tiebasign.data.SignRepository
import cn.crux92.tiebasign.data.db.AccountEntity
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val prefs: Prefs,
    private val repository: SignRepository,
) : ViewModel() {

    val slowMode: StateFlow<Boolean> = prefs.slowMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val useMSign: StateFlow<Boolean> = prefs.useMSign
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val autoSignOnLaunch: StateFlow<Boolean> = prefs.autoSignOnLaunch
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val currentAccountId: StateFlow<Long> = prefs.currentAccountId
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0L)

    val accounts: StateFlow<List<AccountEntity>> = repository.observeAccounts()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setSlowMode(value: Boolean) {
        viewModelScope.launch {
            prefs.setSlowMode(value)
            repository.reloadSettings()
        }
    }

    fun setUseMSign(value: Boolean) {
        viewModelScope.launch {
            prefs.setUseMSign(value)
            repository.reloadSettings()
        }
    }

    fun setAutoSignOnLaunch(value: Boolean) {
        viewModelScope.launch { prefs.setAutoSignOnLaunch(value) }
    }

    fun switchAccount(id: Long) {
        viewModelScope.launch { repository.setCurrentAccount(id) }
    }

    fun deleteAccount(id: Long) {
        viewModelScope.launch { repository.deleteAccount(id) }
    }
}
