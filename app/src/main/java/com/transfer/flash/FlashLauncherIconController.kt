package com.transfer.flash

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.transfer.flash.ui.settings.FlashLauncherIconOption
import com.transfer.flash.ui.settings.FlashLauncherIconPresets

/**
 * Runtime launcher icon switcher backed by `<activity-alias>` entries in `AndroidManifest.xml`.
 *
 * Safety invariant: when switching to a new icon, the target alias is ALWAYS enabled BEFORE any
 * other alias is disabled, using [PackageManager.DONT_KILL_APP]. If the process is killed
 * mid-switch (or if enabling the target fails), the app is never left with zero enabled launcher
 * entries.
 */
class FlashLauncherIconController internal constructor(
    private val getComponentState: (aliasClassName: String) -> Int,
    private val setComponentState: (aliasClassName: String, newState: Int, flags: Int) -> Unit,
) {
    constructor(context: Context) : this(
        getComponentState = { aliasClassName ->
            val appContext = context.applicationContext
            appContext.packageManager.getComponentEnabledSetting(
                ComponentName(appContext.packageName, aliasClassName),
            )
        },
        setComponentState = { aliasClassName, newState, flags ->
            val appContext = context.applicationContext
            appContext.packageManager.setComponentEnabledSetting(
                ComponentName(appContext.packageName, aliasClassName),
                newState,
                flags,
            )
        },
    )

    enum class Preset(
        val id: String,
        val aliasClassName: String,
        val option: FlashLauncherIconOption,
        val defaultEnabledInManifest: Boolean = false,
    ) {
        Default(
            id = FlashLauncherIconPresets.DEFAULT_ID,
            aliasClassName = "$PACKAGE_PREFIX.LauncherDefault",
            option = FlashLauncherIconPresets.Default,
            defaultEnabledInManifest = true,
        ),
        Midnight(
            id = FlashLauncherIconPresets.MIDNIGHT_ID,
            aliasClassName = "$PACKAGE_PREFIX.LauncherMidnight",
            option = FlashLauncherIconPresets.Midnight,
        ),
        Signal(
            id = FlashLauncherIconPresets.SIGNAL_ID,
            aliasClassName = "$PACKAGE_PREFIX.LauncherSignal",
            option = FlashLauncherIconPresets.Signal,
        ),
        Amber(
            id = FlashLauncherIconPresets.AMBER_ID,
            aliasClassName = "$PACKAGE_PREFIX.LauncherAmber",
            option = FlashLauncherIconPresets.Amber,
        ),
        Mono(
            id = FlashLauncherIconPresets.MONO_ID,
            aliasClassName = "$PACKAGE_PREFIX.LauncherMono",
            option = FlashLauncherIconPresets.Mono,
        );

        companion object {
            fun fromId(id: String): Preset? = entries.firstOrNull { it.id.equals(id, ignoreCase = true) }
        }
    }

    val options: List<FlashLauncherIconOption> = Preset.entries.map { it.option }

    /** Returns the ID of the currently active launcher icon preset, defaulting safely to [Preset.Default]. */
    fun currentIconId(): String = currentPreset().id

    /**
     * Resolves the currently active launcher alias from [PackageManager] state.
     *
     * If all aliases are in [PackageManager.COMPONENT_ENABLED_STATE_DEFAULT] (fresh install) or if
     * states are inconsistent/unreadable, falls back safely to [Preset.Default].
     */
    fun currentPreset(): Preset {
        val states = readAllStates()
        val explicitlyEnabled = Preset.entries.filter {
            states[it] == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
        if (explicitlyEnabled.size == 1) {
            return explicitlyEnabled.first()
        }
        if (explicitlyEnabled.size > 1) {
            return explicitlyEnabled.firstOrNull { !it.defaultEnabledInManifest }
                ?: explicitlyEnabled.first()
        }
        return Preset.Default
    }

    /**
     * Switches the active launcher icon to [iconId].
     *
     * @return `true` if component states were updated, or `false` if [iconId] is unknown, already
     * cleanly active (no-op), or enabling the target alias failed.
     */
    fun selectIcon(iconId: String): Boolean {
        val target = Preset.fromId(iconId) ?: return false
        return selectPreset(target)
    }

    /**
     * Switches the active launcher icon to [target].
     *
     * Enables [target] FIRST before disabling any other alias so the app can never be left without
     * an enabled launcher component.
     */
    fun selectPreset(target: Preset): Boolean {
        val states = readAllStates()
        val targetEffectivelyEnabled = isEffectivelyEnabled(target, states.getValue(target))
        val othersAllEffectivelyDisabled = Preset.entries
            .filter { it != target }
            .all { other -> !isEffectivelyEnabled(other, states.getValue(other)) }

        if (targetEffectivelyEnabled && othersAllEffectivelyDisabled) {
            return false
        }

        // 1. Enable the requested alias FIRST so zero-launcher state is impossible.
        if (states.getValue(target) != PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
            val enabled = runCatching {
                setComponentState(
                    target.aliasClassName,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP,
                )
            }.isSuccess
            if (!enabled) return false
        }

        // 2. Disable every other alias that is not already explicitly disabled.
        for (other in Preset.entries) {
            if (other == target) continue
            if (states.getValue(other) != PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
                runCatching {
                    setComponentState(
                        other.aliasClassName,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP,
                    )
                }
            }
        }
        return true
    }

    private fun readAllStates(): Map<Preset, Int> = Preset.entries.associateWith { preset ->
        runCatching { getComponentState(preset.aliasClassName) }
            .getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
    }

    private fun isEffectivelyEnabled(preset: Preset, state: Int): Boolean = when (state) {
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
        PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> preset.defaultEnabledInManifest
        else -> false
    }

    companion object {
        private const val PACKAGE_PREFIX = "com.transfer.flash"
    }
}
