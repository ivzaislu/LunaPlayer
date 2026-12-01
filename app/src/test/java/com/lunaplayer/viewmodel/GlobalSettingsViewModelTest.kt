package com.lunaplayer.viewmodel

import com.lunaplayer.data.SettingsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class GlobalSettingsViewModelTest {
    @Test
    fun `unopened settings read current values on first access and keep their LiveData`() {
        val app = RuntimeEnvironment.getApplication()
        val repository = SettingsRepository.getInstance(app)
        val oldSpeed = repository.getDefaultPlaybackSpeed()
        try {
            repository.setDefaultPlaybackSpeed(1.0f)
            val model = GlobalSettingsViewModel(app)
            repository.setDefaultPlaybackSpeed(1.5f)

            val speed = model.defaultPlaybackSpeed
            assertEquals(1.5f, speed.value ?: 0f, 0.001f)
            assertSame(speed, model.defaultPlaybackSpeed)

            model.setDefaultPlaybackSpeed(1.25f)
            assertEquals(1.25f, speed.value ?: 0f, 0.001f)
            assertEquals(1.25f, repository.getDefaultPlaybackSpeed(), 0.001f)
        } finally {
            repository.setDefaultPlaybackSpeed(oldSpeed)
        }
    }

    @Test
    fun `reopen refreshes used settings without initializing unopened pages`() {
        val app = RuntimeEnvironment.getApplication()
        val repository = SettingsRepository.getInstance(app)
        val oldSpeed = repository.getDefaultPlaybackSpeed()
        try {
            repository.setDefaultPlaybackSpeed(1.0f)
            val model = GlobalSettingsViewModel(app)
            assertEquals(0, model.refreshInitializedValues())
            val speed = model.defaultPlaybackSpeed
            repository.setDefaultPlaybackSpeed(1.5f)
            assertEquals(1, model.refreshInitializedValues())
            assertSame(speed, model.defaultPlaybackSpeed)
            assertEquals(1.5f, speed.value ?: 0f, 0.001f)
        } finally {
            repository.setDefaultPlaybackSpeed(oldSpeed)
        }
    }

    @Test
    fun `setting an unopened preference keeps its persisted value and observer state`() {
        val app = RuntimeEnvironment.getApplication()
        val repository = SettingsRepository.getInstance(app)
        val old = repository.isAutoPipEnabled()
        try {
            val model = GlobalSettingsViewModel(app)
            model.toggleAutoPip(!old)
            assertEquals(!old, model.isAutoPipEnabled.value)
            assertEquals(!old, repository.isAutoPipEnabled())
        } finally {
            repository.setAutoPipEnabled(old)
        }
    }
}
