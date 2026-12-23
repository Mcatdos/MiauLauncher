package dev.obed.miaulauncher.ui

import android.view.View
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import dev.obed.miaulauncher.R

/**
 * Física única de MiauLauncher: todo se mueve con resortes, nada con curvas lineales ni duraciones fijas.
 *
 * Los valores por defecto son los mismos que `spring(dampingRatio = Spring.DampingRatioLowBouncy,
 * stiffness = Spring.StiffnessMediumLow)` de Compose (0.75 y 400): masa 1, rigidez k y razón de
 * amortiguación ζ. El pager y la biblioteca usan el mismo resorte, integrado en Rust.
 */
object Motion {
    /** Spring.DampingRatioLowBouncy */
    const val DAMPING = 0.75f
    /** Spring.StiffnessMediumLow */
    const val STIFFNESS = 400f
    /** Para respuestas al toque (presionar un ícono): misma amortiguación, más rápido. */
    const val STIFFNESS_TOUCH = 1500f
    /** Para cierres: sin rebote para que nada "salte" al desaparecer. */
    const val DAMPING_NONE = 1f

    private val KEYS = mapOf(
        DynamicAnimation.TRANSLATION_X to R.id.spring_tx,
        DynamicAnimation.TRANSLATION_Y to R.id.spring_ty,
        DynamicAnimation.SCALE_X to R.id.spring_sx,
        DynamicAnimation.SCALE_Y to R.id.spring_sy,
        DynamicAnimation.ALPHA to R.id.spring_alpha,
        DynamicAnimation.ROTATION to R.id.spring_rot,
    )

    /** Resorte reutilizable por vista y propiedad: si ya se está moviendo, cambia de destino sin cortes. */
    fun spring(
        v: View,
        prop: DynamicAnimation.ViewProperty,
        to: Float,
        stiffness: Float = STIFFNESS,
        damping: Float = DAMPING,
        startVelocity: Float = Float.NaN,
        end: (() -> Unit)? = null,
    ): SpringAnimation {
        val key = KEYS[prop] ?: R.id.spring_other
        @Suppress("UNCHECKED_CAST")
        val anim = (v.getTag(key) as? SpringAnimation) ?: SpringAnimation(v, prop).also { v.setTag(key, it) }
        anim.spring = (anim.spring ?: SpringForce()).apply {
            this.stiffness = stiffness
            this.dampingRatio = damping
            finalPosition = to
        }
        if (prop == DynamicAnimation.ALPHA) anim.setMinimumVisibleChange(DynamicAnimation.MIN_VISIBLE_CHANGE_ALPHA)
        if (prop == DynamicAnimation.SCALE_X || prop == DynamicAnimation.SCALE_Y) anim.setMinimumVisibleChange(DynamicAnimation.MIN_VISIBLE_CHANGE_SCALE)
        clearEnd(anim)
        if (end != null) {
            val l = object : DynamicAnimation.OnAnimationEndListener {
                override fun onAnimationEnd(a: DynamicAnimation<*>?, canceled: Boolean, value: Float, velocity: Float) {
                    a?.removeEndListener(this)
                    // Sin esto el aviso (que suele capturar la vista) mantiene viva a la Activity destruida.
                    endListeners.remove(a)
                    if (!canceled) end()
                }
            }
            anim.addEndListener(l)
            endListeners[anim] = l
        }
        if (!startVelocity.isNaN()) anim.setStartVelocity(startVelocity)
        anim.start()
        return anim
    }

    private val endListeners = java.util.WeakHashMap<SpringAnimation, DynamicAnimation.OnAnimationEndListener>()

    private fun clearEnd(a: SpringAnimation) {
        endListeners.remove(a)?.let { a.removeEndListener(it) }
    }

    /** Escala uniforme (X e Y a la vez). */
    fun scale(v: View, to: Float, stiffness: Float = STIFFNESS, damping: Float = DAMPING, end: (() -> Unit)? = null) {
        spring(v, DynamicAnimation.SCALE_X, to, stiffness, damping)
        spring(v, DynamicAnimation.SCALE_Y, to, stiffness, damping, end = end)
    }

    fun translate(v: View, x: Float, y: Float, stiffness: Float = STIFFNESS, damping: Float = DAMPING, end: (() -> Unit)? = null) {
        spring(v, DynamicAnimation.TRANSLATION_X, x, stiffness, damping)
        spring(v, DynamicAnimation.TRANSLATION_Y, y, stiffness, damping, end = end)
    }

    fun fade(v: View, to: Float, stiffness: Float = STIFFNESS, end: (() -> Unit)? = null) =
        spring(v, DynamicAnimation.ALPHA, to, stiffness, DAMPING_NONE, end = end)

    /** Detiene los resortes de una vista (para fijar valores a mano). */
    fun cancel(v: View) {
        for (k in KEYS.values + R.id.spring_other) (v.getTag(k) as? SpringAnimation)?.cancel()
    }

    /** Resorte para un valor libre (desenfoque, progreso de un panel…). */
    class Value(
        initial: Float,
        private val stiffness: Float = STIFFNESS,
        private val damping: Float = DAMPING,
        private val onUpdate: (Float) -> Unit,
    ) {
        private val holder = FloatValueHolder(initial)
        private val anim = SpringAnimation(holder).apply {
            spring = SpringForce(initial).setStiffness(stiffness).setDampingRatio(damping)
            setMinimumVisibleChange(0.002f)
            addUpdateListener { _, v, _ -> onUpdate(v) }
        }
        private var endAction: (() -> Unit)? = null

        init {
            anim.addEndListener { _, canceled, _, _ ->
                val e = endAction; endAction = null
                if (!canceled) e?.invoke()
            }
        }

        val value get() = holder.value
        val isRunning get() = anim.isRunning

        /** Detiene el resorte donde esté, sin avisar del final. */
        fun cancel() { endAction = null; if (anim.isRunning) anim.cancel() }

        /** Fija el valor sin animar (por ejemplo mientras el dedo lo arrastra). */
        fun snap(v: Float) {
            if (anim.isRunning) anim.cancel()
            holder.value = v
            onUpdate(v)
        }

        fun animateTo(v: Float, velocity: Float = 0f, damping: Float = this.damping, end: (() -> Unit)? = null) {
            endAction = end
            anim.spring.dampingRatio = damping
            anim.spring.stiffness = stiffness
            anim.spring.finalPosition = v
            anim.setStartVelocity(velocity)
            anim.start()
        }
    }
}
