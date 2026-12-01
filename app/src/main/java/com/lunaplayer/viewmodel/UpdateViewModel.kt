package com.lunaplayer.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import com.lunaplayer.BuildConfig
import com.lunaplayer.R
import com.lunaplayer.data.SettingsRepository
import com.lunaplayer.logic.UpdateInfo
import com.lunaplayer.logic.UpdateManager
import com.lunaplayer.utils.getString

class UpdateViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = SettingsRepository.getInstance(application)
    private val updateManager = UpdateManager(application)
    val isUpdateChannelConfigured: Boolean get() = updateManager.isChannelConfigured

    private val _updateInfo = MutableLiveData<UpdateInfo?>(null)
    val updateInfo: LiveData<UpdateInfo?> = _updateInfo

    private val _downloadProgress = MutableLiveData<Int>()
    val downloadProgress: LiveData<Int> = _downloadProgress

    private val _isCheckingUpdates = MutableLiveData(false)
    val isCheckingUpdates: LiveData<Boolean> = _isCheckingUpdates

    private val _toastMessage = MutableLiveData<String?>()
    val toastMessage: LiveData<String?> = _toastMessage

    init {
        if (isUpdateChannelConfigured) {
            checkUpdatesAuto()
        } else {
            // Не показываем сохранённые предложения APK до настройки канала Luna.
            repository.clearUpdateCache()
            // Внешнее хранилище на ТВ может отвечать медленно. Не блокируем создание Activity.
            viewModelScope.launch(Dispatchers.IO) { updateManager.deleteUpdateFile() }
        }
    }

    private fun checkUpdatesAuto() {
        viewModelScope.launch {
            val currentVersion = BuildConfig.VERSION_NAME
            var hasUpdate = false

            // 1. Проверяем сохраненный кэш
            val savedJson = repository.getLastUpdateInfo()
            if (savedJson != null) {
                val savedInfo = updateManager.fromJson(savedJson)
                if (savedInfo != null && updateManager.isNewer(savedInfo.version, currentVersion)) {
                    _updateInfo.postValue(savedInfo)
                    hasUpdate = true
                } else {
                    withContext(Dispatchers.IO) { updateManager.deleteUpdateFile() }
                    repository.saveUpdateInfo(null)
                }
            }

            if (!hasUpdate) {
                _updateInfo.postValue(null)
            }

            // 2. Проверяем сеть, если прошло достаточно времени (3 часа)
            val lastCheck = repository.getLastUpdateTime()
            if (System.currentTimeMillis() - lastCheck < 10800000) {
                return@launch
            }

            try {
                val info = updateManager.checkForUpdates(currentVersion)
                if (info != null) {
                    _updateInfo.postValue(info)
                    repository.saveUpdateInfo(updateManager.toJson(info))
                } else {
                    repository.saveUpdateInfo(null)
                    _updateInfo.postValue(null)
                }
                repository.setLastUpdateTime(System.currentTimeMillis())
            } catch (_: Exception) {
                // Тихая ошибка при автопроверке
            }
        }
    }

    fun forceCheckUpdates() {
        if (!isUpdateChannelConfigured) return
        if (_isCheckingUpdates.value == true) return
        _isCheckingUpdates.value = true

        viewModelScope.launch {
            try {
                val currentVersion = BuildConfig.VERSION_NAME
                val info = updateManager.checkForUpdates(currentVersion)

                if (info != null) {
                    _updateInfo.postValue(info)
                    repository.saveUpdateInfo(updateManager.toJson(info))
                    _toastMessage.postValue(getString(R.string.update_found, info.version))
                } else {
                    repository.saveUpdateInfo(null)
                    _updateInfo.postValue(null)
                    _toastMessage.postValue(getString(R.string.update_latest))
                }
                repository.setLastUpdateTime(System.currentTimeMillis())

            } catch (_: Exception) {
                _toastMessage.postValue(getString(R.string.update_error))
            } finally {
                _isCheckingUpdates.postValue(false)
            }
        }
    }

    private var downloadJob: Job? = null

    fun startUpdate() {
        if (!isUpdateChannelConfigured) return
        val info = _updateInfo.value ?: return
        // Защита от повторного нажатия: два загрузчика писали бы в один файл
        if (downloadJob?.isActive == true) return
        downloadJob = viewModelScope.launch {
            val file = updateManager.downloadApk(info.downloadUrl) { progress ->
                _downloadProgress.postValue(progress)
            }
            if (file != null) {
                updateManager.installApk(file)
            } else {
                _toastMessage.postValue(getString(R.string.update_download_error))
            }
        }
    }

    fun clearToast() {
        _toastMessage.value = null
    }
}