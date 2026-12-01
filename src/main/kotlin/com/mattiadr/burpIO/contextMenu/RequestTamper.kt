package com.mattiadr.burpIO.contextMenu

import burp.api.montoya.http.execution.RequestEngineOptions
import burp.api.montoya.http.execution.RequestStatus
import burp.api.montoya.http.execution.ResourcePool
import burp.api.montoya.http.execution.Retention
import burp.api.montoya.http.message.HttpRequestResponse
import burp.api.montoya.http.message.params.HttpParameter
import burp.api.montoya.http.message.params.HttpParameterType
import burp.api.montoya.http.message.requests.HttpRequest
import burp.api.montoya.http.message.responses.HttpResponse
import burp.api.montoya.ui.editor.EditorOptions
import com.mattiadr.burpIO.AppContext
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import java.awt.Rectangle
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import javax.swing.JButton
import javax.swing.JComboBox
import javax.swing.JComponent
import javax.swing.JDialog
import javax.swing.JFrame
import javax.swing.JLabel
import javax.swing.JMenuItem
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JSplitPane
import javax.swing.JTabbedPane
import javax.swing.JTable
import javax.swing.JTextField
import javax.swing.KeyStroke
import javax.swing.ListSelectionModel
import javax.swing.Scrollable
import javax.swing.SwingConstants
import javax.swing.SwingUtilities
import javax.swing.table.AbstractTableModel
import javax.swing.table.DefaultTableCellRenderer
import javax.swing.table.TableRowSorter

// toString() returns the display label so the combo boxes show it instead of the enum name (robust even
// when Burp's theming resets a custom cell renderer).
private enum class TamperMode(val value: String) {
	UPDATE_OR_ADD("Update or Add"),        // uses HttpRequest.with*,
	UPDATE_IF_EXISTS("Update if Exists"),  // uses HttpRequest.withUpdated*
	ALWAYS_ADD("Always Add"),              // uses HttpRequest.withAdded*
	;

	override fun toString() = value
}

private enum class TamperLocation(val value: String, val type: HttpParameterType?) {
	HEADER("Header", null),
	URL("Url", HttpParameterType.URL),
	COOKIE("Cookie", HttpParameterType.COOKIE),
	BODY("Body", HttpParameterType.BODY),
	;

	override fun toString() = value
}

private class TamperConfig(
	val mode: TamperMode,
	val location: TamperLocation,
	val name: String,
	val value: String,
) {
	fun tamperRequest(request: HttpRequest): HttpRequest = when (location) {
		TamperLocation.HEADER -> when (mode) {
			TamperMode.UPDATE_OR_ADD -> request.withHeader(name, value)
			TamperMode.UPDATE_IF_EXISTS -> request.withUpdatedHeader(name, value)
			TamperMode.ALWAYS_ADD -> request.withAddedHeader(name, value)
		}
		else -> {
			val param = HttpParameter.parameter(name, value, location.type)
			return when (mode) {
				TamperMode.UPDATE_OR_ADD -> request.withParameter(param)
				TamperMode.UPDATE_IF_EXISTS -> request.withUpdatedParameters(param)
				TamperMode.ALWAYS_ADD -> request.withAddedParameters(param)
			}
		}
	}
}

object RequestTamper {

	/**
	 * One editable row of the tamper dialog: two dropdowns bound to the [TamperMode] / [TamperLocation]
	 * enums, two text fields for the parameter name and value, and an "X" button that removes the row.
	 * [toConfig] snapshots the current widget state into an immutable [TamperConfig].
	 */
	private class TamperRow {
		val modeCombo = JComboBox(TamperMode.entries.toTypedArray())
		val locationCombo = JComboBox(TamperLocation.entries.toTypedArray())
		val nameField = JTextField(15)
		val valueField = JTextField(15)
		val removeButton = JButton("X").apply { margin = Insets(2, 6, 2, 6) }

		fun toConfig() = TamperConfig(
			modeCombo.selectedItem as TamperMode,
			locationCombo.selectedItem as TamperLocation,
			nameField.text,
			valueField.text,
		)
	}

	fun setupMenuItems(menuItems: MutableList<Component>, requestResponses: List<HttpRequestResponse>) {
		JMenuItem("Tamper and Replay").apply {
			addActionListener { showTamperDialog(requestResponses) }
			menuItems.add(this)
		}
	}

	// the dialog is fixed-size; wide enough that the four columns never scroll horizontally
	private val DIALOG_SIZE = Dimension(640, 320)

	/**
	 * Opens the modal tamper dialog. Starts with a single row; the "+ Add" button in the first empty row
	 * appends more, and each row's "X" removes it. On OK, every row is turned into a [TamperConfig] and
	 * handed to [tamperAndReplay]; Cancel / Esc just close.
	 */
	private fun showTamperDialog(requestResponses: List<HttpRequestResponse>) {
		val dialog = JDialog(AppContext.swingUtils.suiteFrame(), "Tamper and Replay", true)
		dialog.layout = BorderLayout()

		// one grid holds the header plus every row so the columns line up as a table; it tracks the
		// viewport width (so nothing scrolls horizontally) but not its height (so rows stay pinned to top)
		val gridPanel = object : JPanel(GridBagLayout()), Scrollable {
			override fun getPreferredScrollableViewportSize(): Dimension = preferredSize
			override fun getScrollableUnitIncrement(r: Rectangle, orientation: Int, direction: Int) = 16
			override fun getScrollableBlockIncrement(r: Rectangle, orientation: Int, direction: Int) = r.height
			override fun getScrollableTracksViewportWidth() = true
			override fun getScrollableTracksViewportHeight() = false
		}
		val rows = ArrayList<TamperRow>()

		val addButton = JButton("+ Add")

		fun rebuild() {
			gridPanel.removeAll()
			val gbc = GridBagConstraints().apply {
				insets = Insets(2, 5, 2, 5)
				anchor = GridBagConstraints.NORTHWEST
				fill = GridBagConstraints.HORIZONTAL
			}

			// header (no header cell above the remove-button column)
			listOf("Mode", "Location", "Name", "Value").forEachIndexed { col, title ->
				gbc.gridx = col
				gbc.gridy = 0
				gbc.weightx = if (col >= 2) 1.0 else 0.0
				gridPanel.add(JLabel(title), gbc)
			}

			// one widget row per TamperRow, ending with its remove button
			rows.forEachIndexed { i, row ->
				gbc.gridy = i + 1
				val cells = listOf(row.modeCombo, row.locationCombo, row.nameField, row.valueField)
				cells.forEachIndexed { col, cell ->
					gbc.gridx = col
					gbc.weightx = if (col >= 2) 1.0 else 0.0
					gridPanel.add(cell, gbc)
				}
				gbc.gridx = 4
				gbc.weightx = 0.0
				gridPanel.add(row.removeButton, gbc)
			}

			// "+ Add" button sits alone in the first empty row below the table
			gbc.gridx = 0
			gbc.gridy = rows.size + 1
			gbc.weightx = 0.0
			gridPanel.add(addButton, gbc)

			gridPanel.revalidate()
			gridPanel.repaint()
			AppContext.userInterface.applyThemeToComponent(dialog)
		}

		fun addRow(): TamperRow {
			val row = TamperRow()
			row.removeButton.addActionListener {
				rows.remove(row)
				rebuild()
			}
			rows.add(row)
			rebuild()
			return row
		}

		addButton.addActionListener { addRow() }

		val okButton = JButton("Replay").apply {
			background = Color(0xDB, 0x61, 0x2F)
			foreground = Color.WHITE
			addActionListener {
				// skip rows with an empty name — they would not tamper anything
				val configs = rows.filter { it.nameField.text.isNotEmpty() }.map { it.toConfig() }
				dialog.dispose()
				tamperAndReplay(requestResponses, configs)
			}
		}
		val cancelButton = JButton("Cancel").apply { addActionListener { dialog.dispose() } }

		val buttonPanel = JPanel(FlowLayout(FlowLayout.RIGHT)).apply {
			add(okButton)
			add(cancelButton)
		}

		val scrollPane = JScrollPane(gridPanel).apply {
			preferredSize = DIALOG_SIZE
			horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_NEVER
		}
		dialog.add(scrollPane, BorderLayout.CENTER)
		dialog.add(buttonPanel, BorderLayout.SOUTH)
		dialog.rootPane.defaultButton = okButton

		// esc closes the dialog, enter triggers OK (via the default button), ctrl+enter adds a row
		val esc = KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0)
		dialog.rootPane.registerKeyboardAction({ dialog.dispose() }, esc, JComponent.WHEN_IN_FOCUSED_WINDOW)
		val ctrlEnter = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.CTRL_DOWN_MASK)
		dialog.rootPane.registerKeyboardAction({
			val row = addRow()
			// focus the new row's name field once layout has settled
			SwingUtilities.invokeLater { row.nameField.requestFocusInWindow() }
		}, ctrlEnter, JComponent.WHEN_IN_FOCUSED_WINDOW)

		// start with a single row
		addRow()
		dialog.pack()
		dialog.setLocationRelativeTo(null)
		dialog.isVisible = true
	}

	private fun tamperAndReplay(requestResponses: List<HttpRequestResponse>, configs: List<TamperConfig>) {
		// create and show result window
		val resultsWindow = ResultsWindow(requestResponses)
		resultsWindow.show()

		// tamper requests
		val tamperedRequests = requestResponses.map { configs.fold(it.request()) { acc, conf -> conf.tamperRequest(acc) } }

		// initialize request engine
		val requestEngine = AppContext.http.createRequestEngine(RequestEngineOptions.requestEngineOptions()
			.withResourcePool(ResourcePool.defaultResourcePool()))

		// queue requests
		tamperedRequests.forEachIndexed { index, request -> requestEngine.queue(request, index.toString()) }

		requestEngine.sendAll { result, _ ->
			val id = result.label().toInt()
			if (result.status() == RequestStatus.RESPONDED) {
				resultsWindow.setTampered(id, result.requestResponse())
			} else {
				resultsWindow.setFailed(id, result.status().name)
			}
			return@sendAll Retention.KEEP
		}
	}

	/** Fixed table columns for the results window. */
	private val RESULT_COLUMNS = listOf("#", "Host", "Method", "Path", "Status", "Length")
	private const val STATUS_QUEUED = "queued"

	/** Foreground used to highlight a Status/Length cell whose value changed from the original. */
	private val CHANGED_CELL_COLOR = Color(0xDB, 0x61, 0x2F)

	/**
	 * Backing model for the results table. Each row pairs an original request/response with its tampered
	 * result once that arrives (via [setTampered]). The numeric id in the first column is the 0-based
	 * insertion order and stays attached to its row through sorting. Status and Length compare the tampered
	 * result against the original: equal values are shown as-is, differences as "original -> new" (status)
	 * or a signed delta "+xxx" / "-xxx" (length). Until the tampered result arrives Status shows "queued".
	 */
	private class ResultsTableModel(initial: List<HttpRequestResponse>) : AbstractTableModel() {
		private class Entry(val original: HttpRequestResponse) {
			var tampered: HttpRequestResponse? = null
			var failure: String? = null
		}

		private val entries = ArrayList(initial.map { Entry(it) })

		/** Sets the tampered result for the row with the given [id] (0-based) and refreshes it. EDT only. */
		fun setTampered(id: Int, requestResponse: HttpRequestResponse) {
			val entry = entries.getOrNull(id) ?: return
			entry.tampered = requestResponse
			fireTableRowsUpdated(id, id)
		}

		/** Marks the row with the given [id] (0-based) as failed, showing [reason] in Status. EDT only. */
		fun setFailed(id: Int, reason: String) {
			val entry = entries.getOrNull(id) ?: return
			entry.failure = reason
			fireTableRowsUpdated(id, id)
		}

		override fun getRowCount() = entries.size
		override fun getColumnCount() = RESULT_COLUMNS.size
		override fun getColumnName(column: Int) = RESULT_COLUMNS[column]
		override fun getColumnClass(columnIndex: Int): Class<*> =
			if (columnIndex == 0) Int::class.javaObjectType else String::class.java
		override fun isCellEditable(rowIndex: Int, columnIndex: Int) = false

		override fun getValueAt(rowIndex: Int, columnIndex: Int): Any {
			val entry = entries[rowIndex]
			val request = entry.original.request()
			return when (columnIndex) {
				0 -> rowIndex
				1 -> request.httpService()?.host() ?: ""
				2 -> request.method()
				3 -> request.path()
				4 -> statusCell(entry)
				5 -> lengthCell(entry)
				else -> ""
			}
		}

		/** The failure reason if it failed; else "queued" until tampered; then the status code, or "original -> new". */
		private fun statusCell(entry: Entry): String {
			entry.failure?.let { return it }
			val tampered = entry.tampered ?: return STATUS_QUEUED
			val original = entry.original.response()?.statusCode()
			val new = tampered.response()?.statusCode() ?: return original?.toString() ?: ""
			return when (original) {
				null, new -> new.toString()
				else -> "$original -> $new"
			}
		}

		/** Empty until tampered; then the length, or the signed delta "+xxx" / "-xxx" when it changed. */
		private fun lengthCell(entry: Entry): String {
			val tampered = entry.tampered ?: return ""
			val original = entry.original.response()?.toByteArray()?.length()
			val new = tampered.response()?.toByteArray()?.length() ?: return original?.toString() ?: ""
			return when (original) {
				null, new -> new.toString()
				else -> (new - original).let { if (it > 0) "+$it" else it.toString() }
			}
		}

		/** The original request/response for [rowIndex]. */
		fun originalAt(rowIndex: Int): HttpRequestResponse = entries[rowIndex].original

		/** The tampered request/response for [rowIndex], or null if it has not arrived (queued/failed). */
		fun tamperedAt(rowIndex: Int): HttpRequestResponse? = entries[rowIndex].tampered

		/** Whether Status is in a neutral (grey) state for [rowIndex]: queued (not yet tampered) or failed. */
		fun isStatusGrey(rowIndex: Int): Boolean {
			val entry = entries[rowIndex]
			return entry.failure != null || entry.tampered == null
		}

		/** Whether the tampered status code differs from the original for [rowIndex]. */
		fun isStatusChanged(rowIndex: Int): Boolean {
			val entry = entries[rowIndex]
			if (entry.failure != null) return false
			val tampered = entry.tampered ?: return false
			val original = entry.original.response()?.statusCode() ?: return false
			return original != (tampered.response()?.statusCode() ?: return false)
		}

		/** Whether the tampered response length differs from the original for [rowIndex]. */
		fun isLengthChanged(rowIndex: Int): Boolean {
			val entry = entries[rowIndex]
			if (entry.failure != null) return false
			val tampered = entry.tampered ?: return false
			val original = entry.original.response()?.toByteArray()?.length() ?: return false
			return original != (tampered.response()?.toByteArray()?.length() ?: return false)
		}
	}

	/**
	 * Results window: a master-detail view with the request/response table on top and a (for now empty)
	 * detail panel below, plus a single Close button. A regular top-level window (resizable and
	 * minimizable), independent of Burp's event loop so Burp stays usable while it is open. Created with
	 * the original [requestResponses]; each row's tampered result is filled in later via [setTampered].
	 */
	private class ResultsWindow(requestResponses: List<HttpRequestResponse>) {
		private val model = ResultsTableModel(requestResponses)
		private val frame = JFrame("Tamper and Replay - Results")

		// detail view: read-only editors, original on the left and tampered on the right, under a tab each
		private val originalRequestEditor = AppContext.userInterface.createHttpRequestEditor(EditorOptions.READ_ONLY)
		private val tamperedRequestEditor = AppContext.userInterface.createHttpRequestEditor(EditorOptions.READ_ONLY)
		private val originalResponseEditor = AppContext.userInterface.createHttpResponseEditor(EditorOptions.READ_ONLY)
		private val tamperedResponseEditor = AppContext.userInterface.createHttpResponseEditor(EditorOptions.READ_ONLY)
		private val detailPane = JTabbedPane().apply {
			preferredSize = Dimension(850, 400)
			addTab("Requests", horizontalSplit(originalRequestEditor.uiComponent(), tamperedRequestEditor.uiComponent()))
			addTab("Responses", horizontalSplit(originalResponseEditor.uiComponent(), tamperedResponseEditor.uiComponent()))
			selectedIndex = 1  // default focus on the Response tab
		}

		init {
			// id column and header are left-aligned (the numeric column would otherwise right-align)
			val leftRenderer = DefaultTableCellRenderer().apply { horizontalAlignment = SwingConstants.LEFT }
			// colors a cell's foreground from its row's model state ([colorFor] returns null = theme default).
			// The color is always reassigned (DefaultTableCellRenderer caches it as a sticky unselected
			// foreground, so a null branch must restore the default rather than leave the previous row's).
			fun stateColorRenderer(colorFor: (modelRow: Int) -> Color?) = object : DefaultTableCellRenderer() {
				override fun getTableCellRendererComponent(
					table: JTable, value: Any?, isSelected: Boolean, hasFocus: Boolean, row: Int, column: Int,
				): Component {
					super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column)
					if (!isSelected) foreground = colorFor(table.convertRowIndexToModel(row)) ?: table.foreground
					return this
				}
			}
			// Status: grey while queued or failed, highlighted when the status code changed, else default
			val statusRenderer = stateColorRenderer { r ->
				when {
					model.isStatusGrey(r) -> Color.GRAY
					model.isStatusChanged(r) -> CHANGED_CELL_COLOR
					else -> null
				}
			}
			// Length: highlighted when it changed, else default
			val lengthRenderer = stateColorRenderer { r -> if (model.isLengthChanged(r)) CHANGED_CELL_COLOR else null }
			// status sorting: changed rows (shown as "original -> new") come first, then unchanged ones,
			// each group ordered alphabetically
			val statusComparator = Comparator<String> { a, b ->
				val aChanged = "->" in a
				val bChanged = "->" in b
				if (aChanged != bChanged) (if (aChanged) -1 else 1) else a.compareTo(b)
			}
			// length sorting: changed rows (shown as a signed delta "+xxx"/"-xxx") come first, then unchanged
			// ones, each group ordered by numeric value (the delta, or the length itself)
			val lengthValue = { s: String -> s.removePrefix("+").toIntOrNull() ?: Int.MIN_VALUE }
			val lengthComparator = Comparator<String> { a, b ->
				val aChanged = a.startsWith("+") || a.startsWith("-")
				val bChanged = b.startsWith("+") || b.startsWith("-")
				if (aChanged != bChanged) (if (aChanged) -1 else 1) else lengthValue(a).compareTo(lengthValue(b))
			}
			val table = JTable(model).apply {
				setSelectionMode(ListSelectionModel.SINGLE_SELECTION)
				rowSorter = TableRowSorter(model).apply {
					setComparator(4, statusComparator)
					setComparator(5, lengthComparator)
				}
				// column widths: # and method are capped thin; the rest share the extra, mostly to path
				columnModel.getColumn(0).apply { preferredWidth = 40; maxWidth = 60; cellRenderer = leftRenderer } // #
				columnModel.getColumn(1).preferredWidth = 220                                         // Host
				columnModel.getColumn(2).apply { preferredWidth = 70; maxWidth = 90 }                 // Method
				columnModel.getColumn(3).preferredWidth = 400                                         // Path
				columnModel.getColumn(4).apply { preferredWidth = 70; cellRenderer = statusRenderer } // Status
				columnModel.getColumn(5).apply { preferredWidth = 70; cellRenderer = lengthRenderer } // Length
				(tableHeader.defaultRenderer as? JLabel)?.horizontalAlignment = SwingConstants.LEFT
			}

			// master-detail: selecting a row shows the original and tampered request/response in the editors
			table.selectionModel.addListSelectionListener { e ->
				if (e.valueIsAdjusting) return@addListSelectionListener
				showDetail(table.selectedRow.takeIf { it >= 0 }?.let(table::convertRowIndexToModel))
			}

			// table takes 1/3 of the height, the detail view 2/3 (their 1:2 preferred heights set the
			// initial divider; resizeWeight keeps the ratio as the window grows)
			val tableScroll = JScrollPane(table).apply { preferredSize = Dimension(850, 200) }
			val splitPane = JSplitPane(JSplitPane.VERTICAL_SPLIT, tableScroll, detailPane).apply {
				resizeWeight = 1.0 / 3
			}

			frame.defaultCloseOperation = JFrame.DISPOSE_ON_CLOSE
			frame.layout = BorderLayout()
			frame.add(splitPane, BorderLayout.CENTER)

			frame.pack()
			AppContext.userInterface.applyThemeToComponent(frame)
			frame.setLocationRelativeTo(null)
		}

		/** Records the tampered result for row [id] (0-based), updating its status and length. EDT only. */
		fun setTampered(id: Int, requestResponse: HttpRequestResponse) = model.setTampered(id, requestResponse)

		/** Marks row [id] (0-based) as failed, showing [reason] in the Status column. EDT only. */
		fun setFailed(id: Int, reason: String) = model.setFailed(id, reason)

		fun show() {
			frame.isVisible = true
		}

		/** Shows the original/tampered request and response for [modelRow] in the editors (null = clear). */
		private fun showDetail(modelRow: Int?) {
			val original = modelRow?.let(model::originalAt)
			val tampered = modelRow?.let(model::tamperedAt)
			originalRequestEditor.request = original?.request() ?: HttpRequest.httpRequest()
			tamperedRequestEditor.request = tampered?.request() ?: HttpRequest.httpRequest()
			originalResponseEditor.response = original?.response() ?: HttpResponse.httpResponse()
			tamperedResponseEditor.response = tampered?.response() ?: HttpResponse.httpResponse()
		}

		/** A 50/50 horizontal split with [left] and [right] side by side. */
		private fun horizontalSplit(left: Component, right: Component) =
			JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, right).apply { resizeWeight = 0.5 }
	}

}
