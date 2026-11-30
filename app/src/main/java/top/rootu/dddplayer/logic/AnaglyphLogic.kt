package top.rootu.dddplayer.logic

import android.content.Context
import android.graphics.Color
import top.rootu.dddplayer.R
import top.rootu.dddplayer.model.AnaglyphCalibration
import top.rootu.dddplayer.model.AnaglyphType
import top.rootu.dddplayer.utils.DuboisMath
import top.rootu.dddplayer.viewmodel.GlassesGroup

object AnaglyphLogic {

    fun getGlassesGroup(type: AnaglyphType): GlassesGroup {
        return when {
            type == AnaglyphType.RC_CUSTOM -> GlassesGroup.RED_CYAN
            type == AnaglyphType.YB_CUSTOM -> GlassesGroup.YELLOW_BLUE
            type == AnaglyphType.GM_CUSTOM -> GlassesGroup.GREEN_MAGENTA
            type.name.startsWith("RC_") -> GlassesGroup.RED_CYAN
            type.name.startsWith("YB_") -> GlassesGroup.YELLOW_BLUE
            type.name.startsWith("GM_") -> GlassesGroup.GREEN_MAGENTA
            type.name.startsWith("RB_") -> GlassesGroup.RED_BLUE
            else -> GlassesGroup.RED_CYAN
        }
    }

    /**
     * Фильтры группы очков. Откалиброванный в визарде фильтр (если калибровка есть) идет первым:
     * он же выбирается по умолчанию.
     */
    fun getFiltersForGroup(group: GlassesGroup, includeCalibrated: Boolean = false): List<AnaglyphType> {
        val calibrated = calibratedFilter(group)
        val filters = baseFilters(group)
        return if (includeCalibrated && calibrated != null) listOf(calibrated) + filters else filters
    }

    private fun baseFilters(group: GlassesGroup): List<AnaglyphType> {
        return when (group) {
            GlassesGroup.RED_CYAN -> listOf(
                AnaglyphType.RC_DUBOIS, AnaglyphType.RC_COLOR,
                AnaglyphType.RC_HALF_COLOR, AnaglyphType.RC_OPTIMIZED,
                AnaglyphType.RC_MONO, AnaglyphType.RC_CUSTOM
            )
            GlassesGroup.YELLOW_BLUE -> listOf(
                AnaglyphType.YB_DUBOIS, AnaglyphType.YB_COLOR,
                AnaglyphType.YB_HALF_COLOR, AnaglyphType.YB_MONO,
                AnaglyphType.YB_CUSTOM
            )
            GlassesGroup.GREEN_MAGENTA -> listOf(
                AnaglyphType.GM_DUBOIS, AnaglyphType.GM_COLOR,
                AnaglyphType.GM_HALF_COLOR, AnaglyphType.GM_MONO,
                AnaglyphType.GM_CUSTOM
            )
            GlassesGroup.RED_BLUE -> listOf(AnaglyphType.RB_MONO)
        }
    }

    fun isCustomType(type: AnaglyphType) = type.name.endsWith("_CUSTOM")

    fun isCalibratedType(type: AnaglyphType) = type.name.endsWith("_CALIBRATED")

    /** Встроенный фильтр группы по умолчанию (замена откалиброванному, если калибровку сбросили). */
    fun defaultFilter(group: GlassesGroup): AnaglyphType = baseFilters(group).first()

    /** Фильтр "Калибровка" группы очков (для красно-синих калибровки нет - только Mono). */
    fun calibratedFilter(group: GlassesGroup): AnaglyphType? = when (group) {
        GlassesGroup.RED_CYAN -> AnaglyphType.RC_CALIBRATED
        GlassesGroup.YELLOW_BLUE -> AnaglyphType.YB_CALIBRATED
        GlassesGroup.GREEN_MAGENTA -> AnaglyphType.GM_CALIBRATED
        GlassesGroup.RED_BLUE -> null
    }

    fun isCalibratable(group: GlassesGroup) = calibratedFilter(group) != null

    /** Название фильтра в настройках. */
    fun filterLabel(context: Context, type: AnaglyphType): String = when {
        isCustomType(type) -> context.getString(R.string.val_custom)
        isCalibratedType(type) -> context.getString(R.string.filter_calibrated)
        else -> type.name
    }

    /**
     * Основные цвета экрана, которые пропускают светофильтры группы (A, B): 0=R, 1=G, 2=B.
     * Дополнительный (чужой) цвет фильтра - остальные основные цвета.
     */
    fun filterPrimaries(group: GlassesGroup): Pair<Set<Int>, Set<Int>> = when (group) {
        GlassesGroup.RED_CYAN -> setOf(0) to setOf(1, 2)
        GlassesGroup.YELLOW_BLUE -> setOf(0, 1) to setOf(2)
        GlassesGroup.GREEN_MAGENTA -> setOf(1) to setOf(0, 2)
        GlassesGroup.RED_BLUE -> setOf(0) to setOf(2)
    }

    /**
     * Начальная калибровка группы (до визарда). Светофильтры неидеальны: красный обычно заметно
     * пропускает голубой свет, а голубой почти не пропускает красный.
     */
    fun defaultCalibration(group: GlassesGroup): AnaglyphCalibration = when (group) {
        GlassesGroup.RED_CYAN -> AnaglyphCalibration(
            leakA = DuboisMath.srgbToLinear(0.35f),
            leakB = DuboisMath.srgbToLinear(0.15f)
        )
        else -> AnaglyphCalibration()
    }

    /** Матрицы фильтра "Калибровка": подавление двоения по утечкам светофильтров, подобранным в визарде. */
    fun calculateCalibrated(group: GlassesGroup, calibration: AnaglyphCalibration): DuboisMath.ResultMatrices {
        val (ownA, ownB) = filterPrimaries(group)
        return DuboisMath.calculateWithCrosstalk(ownA, ownB, calibration.leakA, calibration.leakB)
    }

    fun getCustomPrefix(type: AnaglyphType): String {
        return when (type) {
            AnaglyphType.RC_CUSTOM -> "rc_"
            AnaglyphType.YB_CUSTOM -> "yb_"
            AnaglyphType.GM_CUSTOM -> "gm_"
            else -> "rc_"
        }
    }

    fun getBaseColors(type: AnaglyphType): Pair<Int, Int> {
        return when (type) {
            AnaglyphType.RC_CUSTOM -> Pair(Color.RED, Color.CYAN)
            AnaglyphType.YB_CUSTOM -> Pair(Color.YELLOW, Color.BLUE)
            AnaglyphType.GM_CUSTOM -> Pair(Color.GREEN, Color.MAGENTA)
            else -> Pair(Color.RED, Color.CYAN)
        }
    }

    fun applyHueOffset(baseColor: Int, offset: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(baseColor, hsv)
        // Offset -100..100. 1 unit = ~0.6 degrees. Range +/- ~60 degrees.
        val shift = offset * 0.5940594f
        hsv[0] = (hsv[0] + shift + 360f) % 360f
        return Color.HSVToColor(hsv)
    }

    fun calculateMatrix(
        type: AnaglyphType,
        hueL: Int, hueR: Int,
        leakL: Float, leakR: Float,
        useLms: Boolean
    ): DuboisMath.ResultMatrices {
        if (isCustomType(type)) {
            val (baseL, baseR) = getBaseColors(type)
            val finalL = applyHueOffset(baseL, hueL)
            val finalR = applyHueOffset(baseR, hueR)
            return DuboisMath.calculate(
                DuboisMath.DuboisParams(finalL, finalR, leakL, leakR, useLms)
            )
        } else {
            return getPresetMatrix(type)
        }
    }

    private fun getPresetMatrix(type: AnaglyphType): DuboisMath.ResultMatrices {
        val l: FloatArray
        val r: FloatArray
        when (type) {
            AnaglyphType.RC_DUBOIS -> {
                l = floatArrayOf(0.4154f, 0.4710f, 0.1669f, -0.0458f, -0.0484f, -0.0257f, -0.0547f, -0.0615f, 0.0128f)
                r = floatArrayOf(-0.0109f, -0.0364f, -0.0060f, 0.3756f, 0.7333f, 0.0111f, -0.0651f, -0.1287f, 1.2971f)
            }
            AnaglyphType.RC_HALF_COLOR -> {
                l = floatArrayOf(0.299f, 0.587f, 0.114f, 0f, 0f, 0f, 0f, 0f, 0f)
                r = floatArrayOf(0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
            }
            AnaglyphType.RC_COLOR -> {
                l = floatArrayOf(1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
                r = floatArrayOf(0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
            }
            AnaglyphType.RC_MONO -> {
                l = floatArrayOf(0.299f, 0.587f, 0.114f, 0f, 0f, 0f, 0f, 0f, 0f)
                r = floatArrayOf(0f, 0f, 0f, 0.299f, 0.587f, 0.114f, 0.299f, 0.587f, 0.114f)
            }
            AnaglyphType.RC_OPTIMIZED -> {
                l = floatArrayOf(0.4122f, 0.5604f, 0.2008f, -0.0723f, -0.0409f, -0.0697f, -0.0004f, -0.0011f, 0.1662f)
                r = floatArrayOf(-0.0211f, -0.1121f, -0.0402f, 0.3616f, 0.8075f, 0.0139f, 0.0021f, 0.0002f, 0.8330f)
            }
            AnaglyphType.YB_DUBOIS -> {
                l = floatArrayOf(1.0615f, -0.0585f, -0.0159f, 0.1258f, 0.7697f, -0.0892f, -0.0458f, -0.0838f, -0.0020f)
                r = floatArrayOf(-0.0223f, -0.0593f, -0.0088f, -0.0263f, -0.0348f, -0.0038f, 0.1874f, 0.3367f, 0.7649f)
            }
            AnaglyphType.YB_HALF_COLOR -> {
                l = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f)
                r = floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0.299f, 0.587f, 0.114f)
            }
            AnaglyphType.YB_COLOR -> {
                l = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f)
                r = floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 1f)
            }
            AnaglyphType.YB_MONO -> {
                l = floatArrayOf(0.299f, 0.587f, 0.114f, 0.299f, 0.587f, 0.114f, 0f, 0f, 0f)
                r = floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0.299f, 0.587f, 0.114f)
            }
            AnaglyphType.GM_DUBOIS -> {
                l = floatArrayOf(-0.062f, -0.158f, -0.039f, 0.284f, 0.668f, 0.143f, -0.015f, -0.027f, 0.021f)
                r = floatArrayOf(0.529f, 0.705f, 0.024f, -0.016f, -0.015f, -0.065f, 0.009f, -0.075f, 0.937f)
            }
            AnaglyphType.GM_COLOR -> {
                l = floatArrayOf(0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f)
                r = floatArrayOf(1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 1f)
            }
            AnaglyphType.GM_HALF_COLOR -> {
                l = floatArrayOf(0f, 0f, 0f, 0.299f, 0.587f, 0.114f, 0f, 0f, 0f)
                r = floatArrayOf(1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 1f)
            }
            AnaglyphType.GM_MONO -> {
                l = floatArrayOf(0f, 0f, 0f, 0.299f, 0.587f, 0.114f, 0f, 0f, 0f)
                r = floatArrayOf(0.299f, 0.587f, 0.114f, 0f, 0f, 0f, 0.299f, 0.587f, 0.114f)
            }
            AnaglyphType.RB_MONO -> {
                l = floatArrayOf(0.299f, 0.587f, 0.114f, 0f, 0f, 0f, 0f, 0f, 0f)
                r = floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0.299f, 0.587f, 0.114f)
            }
            else -> {
                l = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
                r = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
            }
        }
        return DuboisMath.ResultMatrices(l, r, true)
    }
}