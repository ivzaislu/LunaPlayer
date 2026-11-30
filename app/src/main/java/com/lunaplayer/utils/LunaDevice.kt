package com.lunaplayer.utils

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration

/** Телевизоры определяем по режиму интерфейса и системным признакам. */
fun Context.isLunaTv(): Boolean =
    (resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION ||
        packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
        packageManager.hasSystemFeature(PackageManager.FEATURE_TELEVISION)
