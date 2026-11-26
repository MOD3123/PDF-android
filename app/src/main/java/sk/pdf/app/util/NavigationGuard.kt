// Copyright 2026 Mano Peniaško
// SPDX-License-Identifier: Apache-2.0

package sk.pdf.app.util

/**
 * Lets a screen with unsaved work veto navigation that does not go through its own back
 * handling (bottom navigation bar, "open file" shortcuts, ...).
 *
 * The active screen registers an interceptor. [run] calls it with the navigation action;
 * if the interceptor returns true it has taken ownership of the action and will invoke it
 * itself once the user has decided (save / discard). Otherwise the action runs immediately.
 */
object NavigationGuard {
    private var interceptor: ((() -> Unit) -> Boolean)? = null

    fun register(value: (() -> Unit) -> Boolean) {
        interceptor = value
    }

    fun unregister(value: (() -> Unit) -> Boolean) {
        if (interceptor === value) interceptor = null
    }

    fun run(action: () -> Unit) {
        val current = interceptor
        if (current == null || !current(action)) action()
    }
}
