package com.yoga.intervals

/**
 * Поза как НАБОР СУСТАВОВ, а не как векторный рисунок.
 *
 * Почему так. Контурный рисунок человека для каждой позы — это длинный путь из десятков
 * команд, который нельзя ни прочитать, ни поправить, а анимация входа требует второго
 * такого же файла. Здесь поза — тринадцать точек, то есть двадцать шесть чисел: правится
 * за минуту, читается глазами, весит сотню байт.
 *
 * Главная выгода: АНИМАЦИЯ ВХОДА ПОЛУЧАЕТСЯ БЕСПЛАТНО. Это интерполяция между двумя
 * наборами координат — отдельного файла не нужно вовсе. И все позы автоматически
 * выглядят одинаково по стилю, потому что рисуются одним кодом.
 *
 * Система координат: 0..100 по обеим осям, начало в ЛЕВОМ НИЖНЕМ углу, пол — линия y=0.
 * При отрисовке ось Y переворачивается (на экране она растёт вниз).
 */
class Pose(
    val nameSa: String,
    val joints: FloatArray,          // 13 точек: x0,y0, x1,y1, ...
    val sideView: Boolean = true,    // сбоку или спереди — влияет на глубину отрисовки
) {
    companion object {
        // порядок суставов зафиксирован: он же порядок в текстовой записи
        const val HEAD = 0
        const val NECK = 1
        const val SHOULDER_L = 2
        const val ELBOW_L = 3
        const val HAND_L = 4
        const val SHOULDER_R = 5
        const val ELBOW_R = 6
        const val HAND_R = 7
        const val HIP = 8
        const val KNEE_L = 9
        const val FOOT_L = 10
        const val KNEE_R = 11
        const val FOOT_R = 12
        const val COUNT = 13

        /** Кости: пары индексов. Голова рисуется кругом, а не костью. */
        val BONES = arrayOf(
            intArrayOf(NECK, HIP),                  // позвоночник
            intArrayOf(NECK, SHOULDER_L), intArrayOf(SHOULDER_L, ELBOW_L),
            intArrayOf(ELBOW_L, HAND_L),
            intArrayOf(NECK, SHOULDER_R), intArrayOf(SHOULDER_R, ELBOW_R),
            intArrayOf(ELBOW_R, HAND_R),
            intArrayOf(HIP, KNEE_L), intArrayOf(KNEE_L, FOOT_L),
            intArrayOf(HIP, KNEE_R), intArrayOf(KNEE_R, FOOT_R),
        )

        /** Кости ДАЛЬНЕЙ стороны — рисуются приглушённо, это и создаёт объём. */
        val FAR_BONES = setOf(1, 2, 3, 7, 8)        // индексы в BONES: левая рука и нога

        /**
         * Разбор текстовой записи «x:y x:y …» — тринадцать пар через пробел.
         * Именно в таком виде позы хранятся в блоках: строку видно целиком,
         * её можно поправить в текстовом редакторе и переслать сообщением.
         */
        fun parse(nameSa: String, s: String, sideView: Boolean = true): Pose {
            val parts = s.trim().split(Regex("\\s+"))
            require(parts.size == COUNT) {
                "поза $nameSa: ожидалось $COUNT точек, получено ${parts.size}"
            }
            val j = FloatArray(COUNT * 2)
            for (i in 0 until COUNT) {
                val xy = parts[i].split(":")
                require(xy.size == 2) { "поза $nameSa: точка $i не в формате x:y" }
                j[i * 2] = xy[0].toFloat()
                j[i * 2 + 1] = xy[1].toFloat()
            }
            return Pose(nameSa, j, sideView)
        }
    }

    /**
     * Промежуточное положение между этой позой и целевой.
     * t = 0 — эта поза, t = 1 — целевая. Это и есть вся анимация входа.
     */
    fun lerp(to: Pose, t: Float): FloatArray {
        val k = t.coerceIn(0f, 1f)
        val out = FloatArray(joints.size)
        for (i in joints.indices) {
            out[i] = joints[i] + (to.joints[i] - joints[i]) * k
        }
        return out
    }

    /**
     * Проверка правдоподобия: длины костей не должны меняться между позами одной
     * фигуры больше чем на допуск. Человек не растягивается — если проверка падает,
     * ошибка в координатах, и лучше узнать об этом на сборке, а не на экране.
     */
    fun boneLengths(): FloatArray = FloatArray(BONES.size) { b ->
        val (a, c) = BONES[b].let { it[0] to it[1] }
        val dx = joints[a * 2] - joints[c * 2]
        val dy = joints[a * 2 + 1] - joints[c * 2 + 1]
        kotlin.math.sqrt(dx * dx + dy * dy)
    }
}
