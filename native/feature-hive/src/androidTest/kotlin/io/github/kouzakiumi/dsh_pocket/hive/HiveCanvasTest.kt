package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class HiveCanvasTest {

    @get:Rule
    val rule = createComposeRule()

    private val labels = HiveCanvasLabels(
        emptyTitle = "No hive devices",
        canvasDescription = "Hive map",
        statusLabel = { status -> status.name },
        deviceDescription = { device, count -> "${device.name}, $count agents" },
        cellDescription = { cell, status -> "${cell.label}, $status" },
        selectedSuffix = "selected",
    )

    @Test
    fun emptyHiveRendersCallerSuppliedEmptyState() {
        rule.setContent {
            DshTheme(darkTheme = false) {
                HiveCanvas(
                    state = HiveCanvasState(),
                    labels = labels,
                    modifier = Modifier.size(360.dp, 300.dp),
                )
            }
        }

        rule.onNodeWithTag(HiveCanvasTags.Root).assertIsDisplayed()
        rule.onNodeWithTag(HiveCanvasTags.Empty).assertIsDisplayed()
        rule.onNodeWithText("No hive devices").assertIsDisplayed()
    }

    @Test
    fun populatedHiveExposesAccessibilityAndHandlesTapAndLongPress() {
        val selectedCells = mutableListOf<String?>()
        val selectedDevices = mutableListOf<Int>()
        val longPressed = mutableListOf<String>()
        var state by mutableStateOf(
            HiveCanvasState(
                devices = listOf(
                    HiveCanvasDevice(id = "d1", name = "Phone", online = true, cellIds = listOf("c1", "c2")),
                    HiveCanvasDevice(id = "d2", name = "Desktop", online = false, cellIds = listOf("c3")),
                ),
                cells = listOf(
                    HiveCanvasCell(id = "c1", deviceIndex = 0, label = "A", status = HiveCellStatus.Busy, progress = 0.6f),
                    HiveCanvasCell(id = "c2", deviceIndex = 0, label = "B", status = HiveCellStatus.Waiting),
                    HiveCanvasCell(id = "c3", deviceIndex = 1, label = "C", status = HiveCellStatus.Offline),
                ),
                links = listOf(HiveCanvasLink(0, 1, active = true)),
                pulses = listOf(HiveCanvasPulse(id = "p1", fromCellId = "c1", toCellId = "c3", progress = 0.4f)),
                selectedCellId = "c1",
            ),
        )

        rule.setContent {
            DshTheme(darkTheme = true) {
                HiveCanvas(
                    state = state,
                    labels = labels,
                    modifier = Modifier.size(390.dp, 340.dp),
                    onSelectCell = { id ->
                        selectedCells.add(id)
                        state = state.copy(selectedCellId = id)
                    },
                    onSelectDevice = { index -> selectedDevices.add(index) },
                    onLongPressCell = { id -> longPressed.add(id) },
                )
            }
        }

        rule.onNodeWithTag(HiveCanvasTags.Root).assertIsDisplayed()
        rule.onNodeWithTag(HiveCanvasTags.cell("c1"))
            .assertIsDisplayed()
            .assertIsSelected()
            .assertContentDescriptionEquals("A, Busy, selected")
        rule.onNodeWithTag(HiveCanvasTags.cell("c2")).performClick()
        assertEquals(listOf<String?>("c2"), selectedCells)

        rule.onNodeWithTag(HiveCanvasTags.cell("c2")).performTouchInput { longClick() }
        assertEquals(listOf("c2"), longPressed)

        rule.onNodeWithTag(HiveCanvasTags.device("d1"))
            .assertIsDisplayed()
            .assertContentDescriptionEquals("Phone, 2 agents")
            .performClick()
        assertEquals(listOf(0), selectedDevices)
    }
}
