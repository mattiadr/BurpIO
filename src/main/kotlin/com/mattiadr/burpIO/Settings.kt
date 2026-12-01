package com.mattiadr.burpIO

import burp.api.montoya.ui.settings.SettingsPanelBuilder
import burp.api.montoya.ui.settings.SettingsPanelPersistence
import burp.api.montoya.ui.settings.SettingsPanelSetting
import burp.api.montoya.ui.settings.SettingsPanelWithData
import com.mattiadr.burpIO.contextMenu.CopyAsMarkdown
import kotlin.properties.ReadOnlyProperty
import kotlin.reflect.KProperty

object Settings {

	// Must stay declared above every `by ...Setting()` property: each delegate registers
	// itself against this builder while the object is initializing, so the builder has to
	// exist first (otherwise it would be read as null and withSetting would throw).
	private val settingsPanelBuilder = SettingsPanelBuilder.settingsPanel()
		.withPersistence(SettingsPanelPersistence.USER_SETTINGS)
		.withTitle("BurpIO")
		.withKeywords("BurpIO")

	/**
	 * Copy as Markdown Settings
	 */
	val copyAsMarkdown_mdFlavor: String by listSetting(
		"Markdown Flavor", CopyAsMarkdown.MdFlavor.entries.map { it.name }, "Markdown",
		"Copy as Markdown | Markdown Flavor to use for wrapping Requests and Responses."
	)
	val copyAsMarkdown_requestHeaders: List<String> by stringListSetting(
		"Request Headers", listOf("Host", "Authorization", "Cookie"),
		"Copy as Markdown | Request Headers to keep when copying."
	)
	val copyAsMarkdown_cookies: List<String> by stringListSetting(
		"Cookies", listOf(),
		"Copy as Markdown | Cookies to keep when copying, even if \"Cookie\" is not in Request Headers."
	)
	val copyAsMarkdown_responseHeaders: List<String> by stringListSetting(
		"Response Headers", listOf("Date", "Location", "Authorization", "Set-Cookie"),
		"Copy as Markdown | Response Headers to keep when copying."
	)
	val copyAsMarkdown_bodyTruncate: Int by integerSetting(
		"Body Truncate", 1000,
		"Copy as Markdown | Truncate bodies after this many characters."
	)
	val copyAsMarkdown_selectionContext: Int by integerSetting(
		"Selection Context", 250,
		"Copy as Markdown | When copying with a selection also copy this many characters before and after the selection."
	)

	/**
	 * Quick Session Settings
	 */
	val quickSession_sessionHeaders: List<String> by stringListSetting(
		"Session Headers", listOf("Authorization", "Cookie"),
		"Quick Session | Request Headers to store in a session."
	)

	/**
	 * Request Tamper Settings
	 */
	val requestTamper_maxDiffSize: Int by sizeSetting(
		"Max Diff Size", "1m",
		"Request Tamper | Skip diffing responses larger than this size."
	)
	val requestTamper_maxInlineDiffLine: Int by sizeSetting(
		"Max Inline Diff Line", "10k",
		"Request Tamper | Skip intraline diff highlighting for lines longer than this."
	)

	private lateinit var settingsPanel: SettingsPanelWithData

	/**
	 * Builds the panel from every setting registered by the delegates above and keeps a
	 * reference so their getters can read live values. Must be called once (at extension
	 * startup) before any setting property is accessed, as the getters rely on [settingsPanel].
	 */
	fun buildSettingsPanel(): SettingsPanelWithData {
		settingsPanel = settingsPanelBuilder.build()
		return settingsPanel
	}

	/**
	 * Delegate that registers its [SettingsPanelSetting] as soon as the property is created,
	 * and reads the live value back from the built panel on every access.
	 */
	private class SettingDelegate<T>(
		setting: SettingsPanelSetting,
		private val reader: () -> T,
	) : ReadOnlyProperty<Any?, T> {
		init {
			settingsPanelBuilder.withSetting(setting)
		}

		override fun getValue(thisRef: Any?, property: KProperty<*>): T = reader()
	}

	private fun stringSetting(name: String, default: String = "", description: String? = null) =
		SettingDelegate(if (description == null) {
			SettingsPanelSetting.stringSetting(name, default)
		} else {
			SettingsPanelSetting.stringSetting(description, name, default)
		}) {
			settingsPanel.getString(name)
		}

	private fun stringListSetting(name: String, default: List<String> = listOf(), description: String? = null) =
		SettingDelegate(if (description == null) {
			SettingsPanelSetting.stringSetting(name, default.joinToString(",") { it.trim() })
		} else {
			SettingsPanelSetting.stringSetting(description, name, default.joinToString(",") { it.trim() })
		}) {
			settingsPanel.getString(name).split(",").map { it.trim() }.filter { it.isNotEmpty() }
		}

	private fun integerSetting(name: String, default: Int = 0, description: String? = null) =
		SettingDelegate(if (description == null) {
			SettingsPanelSetting.integerSetting(name, default)
		} else {
			SettingsPanelSetting.integerSetting(description, name, default)
		}) {
			settingsPanel.getInteger(name)
		}

	private fun booleanSetting(name: String, default: Boolean = false, description: String? = null) =
		SettingDelegate(if (description == null) {
			SettingsPanelSetting.booleanSetting(name, default)
		} else {
			SettingsPanelSetting.booleanSetting(description, name, default)
		}) {
			settingsPanel.getBoolean(name)
		}

	/**
	 * Size setting stored as text so the user can use k/m suffixes (e.g. "500k", "2m"); the value is
	 * returned as an Int in bytes. [default] must be a valid size string, and an invalid user value falls
	 * back to it.
	 */
	private fun sizeSetting(name: String, default: String, description: String? = null) =
		SettingDelegate(if (description == null) {
			SettingsPanelSetting.stringSetting(name, default)
		} else {
			SettingsPanelSetting.stringSetting(description, name, default)
		}) {
			parseSize(settingsPanel.getString(name)) ?: parseSize(default) ?: 0
		}

	/** Parses a size like "1024", "500k", or "2m" (case-insensitive, k = 1000, m = 1000000) into bytes. */
	private fun parseSize(raw: String): Int? {
		val s = raw.trim().lowercase()
		if (s.isEmpty()) return null
		val multiplier = when (s.last()) {
			'k' -> 1_000L
			'm' -> 1_000_000L
			else -> 1L
		}
		val number = (if (multiplier == 1L) s else s.dropLast(1)).trim()
		val value = number.toLongOrNull()?.takeIf { it >= 0 } ?: return null
		return (value * multiplier).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
	}

	private fun listSetting(name: String, values: List<String>, defaultValue: String?, description: String? = null) =
		SettingDelegate(if (description == null) {
			SettingsPanelSetting.listSetting(name, values, defaultValue)
		} else {
			SettingsPanelSetting.listSetting(description, name, values, defaultValue)
		}) {
			settingsPanel.getString(name)
		}
}
