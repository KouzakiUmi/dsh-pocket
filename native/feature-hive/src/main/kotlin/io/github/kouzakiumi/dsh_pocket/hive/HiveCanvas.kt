package io.github.kouzakiumi.dsh_pocket.hive

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import io.github.kouzakiumi.dsh_pocket.chat.ChatAgentMark
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import io.github.kouzakiumi.dsh_pocket.core.design.contrastRatio
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.DshSpace
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Stable test tags for Compose UI regressions. */
object HiveCanvasTags {
    const val Root = "hive-canvas"
    const val Empty = "hive-canvas-empty"
    const val Viewport = "hive-canvas-viewport"
    fun cell(cellId: String): String = "hive-cell:$cellId"
    fun device(deviceId: String): String = "hive-device:$deviceId"
}

/** Palette matching `HiveTint` in `app/lib/ui/hive/hive_map.dart`. */
@Immutable
data class HiveCanvasTint(
    val dark: Boolean,
    val honey: Color,
    val accent: Color,
    val ink: Color,
    val ghost: Color,
    val cell: Color,
    val plate: Color,
    val rim: Color,
    val shadow: Color,
    val solid: Color,
) {
    // The separator behind stacked avatars may be translucent. A step label must not be.
    val onHoney: Color = listOf(ink, solid, Color.Black, Color.White)
        .firstOrNull { it.alpha == 1f && contrastRatio(it, honey) >= 4.5 } ?: Color.Black
}

/** Builds a [HiveCanvasTint] from the active [DshThemeTokens] and Material scheme. */
@Composable
fun rememberHiveCanvasTint(): HiveCanvasTint {
    val dark = DshThemeTokens.isDark
    val scheme = MaterialTheme.colorScheme
    val surfaces = DshThemeTokens.surfaces
    val hasPack = DshThemeTokens.style.pack != null
    return remember(dark, scheme, surfaces, hasPack) {
        if (!hasPack) {
            HiveCanvasTint(
                dark = dark,
                honey = if (dark) Color(0xFFF0B548) else Color(0xFFD9931A),
                accent = scheme.primary,
                ink = scheme.onSurfaceVariant,
                ghost = if (dark) Color(0xFFBECDFF) else Color(0xFF425AA0),
                cell = if (dark) Color(0xF53E465E) else Color(0xF7FFFFFF),
                plate = Color.White.copy(alpha = if (dark) 0.055f else 0.5f),
                rim = if (dark) Color(0x1FFFFFFF) else Color(0x295064A0),
                shadow = if (dark) Color(0x59000000) else Color(0x29324690),
                solid = if (dark) Color(0xFF262A36) else Color(0xFFFBFCFF),
            )
        } else {
            HiveCanvasTint(
                dark = dark,
                honey = lerp(scheme.tertiary, scheme.primary, 0.25f),
                accent = scheme.primary,
                ink = scheme.onSurfaceVariant,
                ghost = lerp(scheme.onSurfaceVariant, scheme.primary, 0.18f),
                cell = surfaces.card.effectiveFill(surfaces.blurEnabled),
                plate = surfaces.card.fill,
                rim = surfaces.card.hairline,
                shadow = scheme.scrim.copy(alpha = if (dark) 0.35f else 0.16f),
                solid = surfaces.sheet.fallbackFill,
            )
        }
    }
}

/** Public immutable room state consumed by [HiveCanvas]. */
@Immutable
data class HiveCanvasState(
    val devices: List<HiveCanvasDevice> = emptyList(),
    val cells: List<HiveCanvasCell> = emptyList(),
    val links: List<HiveCanvasLink> = emptyList(),
    val pulses: List<HiveCanvasPulse> = emptyList(),
    val selectedCellId: String? = null,
    val selectedDeviceIndex: Int? = null,
    val roomy: Boolean = false,
    val largestCellRadius: Float = 31f,
    val spread: Float = 1f,
    val across: Float = 15.2f,
    val showDeviceLabels: Boolean = true,
    val showCellLabels: Boolean = true,
    val gesturesEnabled: Boolean = true,
    val minScale: Float = 0.75f,
    val maxScale: Float = 2.5f,
    val related: Set<String>? = null,
    val signals: List<HiveCanvasSignal> = emptyList(),
    val scrubbing: Boolean = false,
)

/**
 * Pure Compose `Canvas` honeycomb map replacing `NativeHiveCanvas` + texture channel.
 *
 * - Renders nest radial glows, ghost honeycomb background, rounded gap links, travelling
 *   message pulses, and point-up occupied cell plates with shadows and status rings.
 * - Overlays lightweight accessible nodes for each device and cell so TalkBack, click,
 *   and long-press work without embedded views or `PlatformView`.
 * - Supports pan, pinch-to-zoom, and double-tap viewport reset when [HiveCanvasState.gesturesEnabled].
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HiveCanvas(
    state: HiveCanvasState,
    labels: HiveCanvasLabels,
    modifier: Modifier = Modifier,
    tint: HiveCanvasTint = rememberHiveCanvasTint(),
    onSelectCell: ((String?) -> Unit)? = null,
    onSelectDevice: ((Int) -> Unit)? = null,
    onLongPressCell: ((String) -> Unit)? = null,
    onViewportChange: ((HiveCanvasViewport) -> Unit)? = null,
) {
    val currentOnSelectCell by rememberUpdatedState(onSelectCell)
    val currentOnSelectDevice by rememberUpdatedState(onSelectDevice)
    val currentOnLongPressCell by rememberUpdatedState(onLongPressCell)
    val currentOnViewportChange by rememberUpdatedState(onViewportChange)

    BoxWithConstraints(
        modifier = modifier
            .clipToBounds()
            .testTag(HiveCanvasTags.Root)
            .semantics { contentDescription = labels.canvasDescription },
    ) {
        if (state.devices.isEmpty() && state.cells.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(DshSpace.xl)
                    .testTag(HiveCanvasTags.Empty),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = labels.emptyTitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = tint.ink,
                    textAlign = TextAlign.Center,
                )
            }
            return@BoxWithConstraints
        }

        val density = LocalDensity.current
        val widthDp = maxWidth.value
        val heightDp = maxHeight.value
        val logicalSize = remember(widthDp, heightDp) { HiveSize(widthDp, heightDp) }

        val deviceCellLists = remember(state.devices, state.cells) {
            state.devices.mapIndexed { index, device ->
                if (device.cellIds.isNotEmpty()) {
                    device.cellIds
                } else {
                    state.cells.filter { it.deviceIndex == index }.map { it.id }
                }
            }
        }
        val linkPairs = remember(state.links) {
            state.links.map { it.fromDevice to it.toDevice }
        }
        val layout = remember(
            logicalSize,
            deviceCellLists,
            linkPairs,
            state.largestCellRadius,
            state.spread,
            state.across,
            state.roomy,
        ) {
            val effectiveLargest = if (state.roomy) 50f else state.largestCellRadius
            val effectiveSpread = if (state.roomy) 0.62f else state.spread
            val effectiveAcross = if (state.roomy) 15.2f else state.across
            HiveCanvasLayout.of(
                size = logicalSize,
                devices = deviceCellLists,
                joined = linkPairs,
                largest = effectiveLargest,
                spread = effectiveSpread,
                across = effectiveAcross,
            )
        }

        val cellById = remember(state.cells) { state.cells.associateBy { it.id } }
        val mates = state.related ?: remember(layout, state.selectedCellId) { layout.matesOf(state.selectedCellId) }
        val motion = rememberHiveMotion(layout, state.signals, state.scrubbing)
        val routes = remember(layout, state.selectedCellId, mates) {
            val from = state.selectedCellId
            if (from == null || from !in layout.cells) emptyList() else mates.filter { it in layout.cells }
                .map { buildPolylinePath(layout.route(from, it).points) }
        }
        var viewport by remember { mutableStateOf(HiveCanvasViewport()) }
        val currentViewport by rememberUpdatedState(viewport)
        val currentLogicalSize by rememberUpdatedState(logicalSize)

        fun updateViewport(next: HiveCanvasViewport) {
            val clamped = clampHiveViewport(next, currentLogicalSize, state.minScale, state.maxScale)
            viewport = clamped
            currentOnViewportChange?.invoke(clamped)
        }

        val innerHexPath = remember(layout.radius) {
            buildHexagonPath(radius = max(4f, layout.radius - 3f), soft = 0.26f)
        }
        val outerHexPath = remember(layout.radius) {
            buildHexagonPath(radius = layout.radius + 2.5f, soft = 0.2f)
        }
        val linkPaths = remember(layout.links) {
            layout.links.map { link -> buildPolylinePath(link.points) }
        }
        val dashedEffect = remember { PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f) }

        var gestureModifier = Modifier
            .fillMaxSize()
            .testTag(HiveCanvasTags.Viewport)
        if (state.gesturesEnabled) {
            val transform = rememberTransformableState { zoom, pan, _ ->
                val next = HiveCanvasViewport(
                    scale = currentViewport.scale * zoom,
                    offset = HivePoint(
                        x = currentViewport.offset.x + pan.x / density.density,
                        y = currentViewport.offset.y + pan.y / density.density,
                    ),
                )
                updateViewport(next)
            }
            gestureModifier = gestureModifier
                // Leave normal one-finger page scrolling to the overview while the map fits.
                .transformable(transform, canPan = { currentViewport.scale > 1f })
                .pointerInput(layout, density.density) {
                    detectTapGestures(
                        onDoubleTap = { updateViewport(HiveCanvasViewport()) },
                        onTap = { px ->
                            val screenDp = HivePoint(px.x / density.density, px.y / density.density)
                            val hitCell = hiveHitTestCell(layout, screenDp, currentViewport)
                            if (hitCell != null) {
                                val hit = cellById[hitCell]
                                if (hit?.devicePlaceholder == true) currentOnSelectDevice?.invoke(hit.deviceIndex)
                                else currentOnSelectCell?.invoke(hitCell)
                                return@detectTapGestures
                            }
                            val hitDevice = hiveHitTestDevice(layout, screenDp, currentViewport)
                            if (hitDevice != null) {
                                currentOnSelectDevice?.invoke(hitDevice)
                            } else {
                                currentOnSelectCell?.invoke(null)
                            }
                        },
                        onLongPress = { px ->
                            val screenDp = HivePoint(px.x / density.density, px.y / density.density)
                            hiveHitTestCell(layout, screenDp, currentViewport)?.let { cellId ->
                                currentOnLongPressCell?.invoke(cellId)
                            }
                        },
                    )
                }
        }

        Box(modifier = gestureModifier) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val dpScale = density.density
                withTransform({
                    translate(
                        left = viewport.offset.x * dpScale,
                        top = viewport.offset.y * dpScale,
                    )
                    scale(
                        scaleX = viewport.scale * dpScale,
                        scaleY = viewport.scale * dpScale,
                        pivot = Offset.Zero,
                    )
                }) {
                    drawHiveBackground(layout, tint, innerHexPath, linkPaths, state.links)
                    for (route in routes) drawPath(route, tint.accent.copy(alpha = .65f),
                        style = Stroke(width = 1.8f, pathEffect = dashedEffect))
                    drawHivePulses(layout, state.pulses, tint)
                    for (flight in motion.flights) {
                        val elapsed = flight.elapsed.value
                        val signal = flight.signal
                        if (elapsed < flight.duration) {
                            val t = elapsed / flight.duration
                            val eased = if (t < .5f) 2 * t * t else 1 - 2 * (1 - t) * (1 - t)
                            val pulse = HiveCanvasPulse(signal.id, signal.from, flight.to, eased)
                            drawHivePulses(layout, listOf(pulse), tint, signal.ask)
                        } else if (signal.done || signal.to.isNotEmpty()) {
                            val at = layout.cells[flight.to] ?: continue
                            val t = ((elapsed - flight.duration) / 1500f).coerceIn(0f, 1f)
                            drawCircle(tint.honey.copy(alpha = (1 - t) * .65f), layout.radius * (1 + t * 1.8f),
                                Offset(at.x, at.y), style = Stroke(width = 2f))
                        }
                    }
                    drawHiveCells(
                        layout = layout,
                        cellById = cellById,
                        selectedCellId = state.selectedCellId,
                        mates = mates,
                        tint = tint,
                        outerHexPath = outerHexPath,
                        innerHexPath = innerHexPath,
                        dashedEffect = dashedEffect,
                    )
                }
            }

            // Accessible cell hit overlays aligned with the current viewport transform.
            for ((cellId, center) in layout.cells) {
                val cell = cellById[cellId] ?: continue
                val screen = hiveWorldToScreen(center, viewport)
                val sizeDp = (layout.radius * 1.9f * viewport.scale).coerceAtLeast(24f)
                val isSelected = if (cell.devicePlaceholder) state.selectedDeviceIndex == cell.deviceIndex
                    else state.selectedCellId == cellId
                val statusText = labels.statusLabel(cell.status)
                val description = buildString {
                    append(labels.cellDescription(cell, statusText))
                    if (isSelected && labels.selectedSuffix.isNotBlank()) {
                        append(", ")
                        append(labels.selectedSuffix)
                    }
                }
                Box(
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                x = ((screen.x - sizeDp / 2f) * density.density).roundToInt(),
                                y = ((screen.y - sizeDp / 2f) * density.density).roundToInt(),
                            )
                        }
                        .size(sizeDp.dp)
                        .alpha(if (state.selectedCellId != null && !isSelected && cellId !in mates) .32f else 1f)
                        .testTag(HiveCanvasTags.cell(cellId))
                        .semantics {
                            contentDescription = description
                            role = Role.Button
                            selected = isSelected
                        }
                        .combinedClickable(
                            enabled = state.gesturesEnabled,
                            onClick = {
                                if (cell.devicePlaceholder) currentOnSelectDevice?.invoke(cell.deviceIndex)
                                else currentOnSelectCell?.invoke(cellId)
                            },
                            onLongClick = onLongPressCell?.let { cb -> { cb(cellId) } },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    val mark = (sizeDp * .48f).roundToInt().coerceIn(13, 42)
                    if (cell.devicePlaceholder) {
                        HiveDeviceIcon(state.devices[cell.deviceIndex].phone, mark, tint.ink)
                    } else if (cell.agent == HIVE_ROOM_YOU) {
                        Canvas(Modifier.size(mark.dp)) {
                            val stroke = Stroke(width = size.width * .07f, cap = StrokeCap.Round)
                            drawCircle(tint.ink, size.width * .17f, Offset(size.width * .5f, size.height * .29f), style = stroke)
                            drawArc(tint.ink, 180f, 180f, false, Offset(size.width * .18f, size.height * .58f),
                                Size(size.width * .64f, size.height * .55f), style = stroke)
                        }
                    } else if (cell.agent != null) {
                        ChatAgentMark(cell.agent, cell.label, mark)
                    } else if (state.showCellLabels && cell.label.isNotBlank()) {
                        Text(
                            text = cell.label,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            ),
                            color = if (cell.status == HiveCellStatus.Offline) {
                                tint.ink.copy(alpha = 0.55f)
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 2.dp),
                        )
                    }
                }
            }

            // Accessible device labels anchored under each device cluster.
            if (state.showDeviceLabels) {
                for (index in layout.names.indices) {
                    val device = state.devices.getOrNull(index) ?: continue
                    val anchor = hiveWorldToScreen(layout.names[index], viewport)
                    val group = deviceCellLists[index].mapNotNull(cellById::get).filter { !it.devicePlaceholder && it.id != HIVE_ROOM_YOU }
                    val cellCount = group.size
                    val working = group.count { it.busy }
                    val waits = group.any { it.status == HiveCellStatus.Waiting }
                    val isDeviceSelected = state.selectedDeviceIndex == index
                    val labelWidth = if (working > 0 || waits) 138f else 104f
                    val labelHeight = 28f
                    Box(
                        modifier = Modifier
                            .offset {
                                IntOffset(
                                    x = ((anchor.x - labelWidth / 2f).coerceIn(0f, max(0f, widthDp - labelWidth)) *
                                        density.density).roundToInt(),
                                    y = ((anchor.y - labelHeight / 2f) * density.density).roundToInt(),
                                )
                            }
                            .size(labelWidth.dp, labelHeight.dp)
                            .testTag(HiveCanvasTags.device(device.id))
                            .semantics {
                                contentDescription = labels.deviceDescription(device, cellCount)
                                role = Role.Button
                                selected = isDeviceSelected
                            }
                            .combinedClickable(
                                enabled = state.gesturesEnabled && onSelectDevice != null,
                                onClick = { currentOnSelectDevice?.invoke(index) },
                            )
                            .padding(horizontal = DshSpace.xs, vertical = 2.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(Modifier.background(tint.plate, CircleShape).padding(horizontal = 6.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                            HiveDeviceIcon(device.phone, 13, tint.ink)
                            Text(
                                text = device.name,
                                modifier = Modifier.weight(1f, fill = false),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = if (isDeviceSelected) FontWeight.Bold else FontWeight.Medium,
                                ),
                                color = when {
                                    isDeviceSelected -> tint.accent
                                    !device.online -> tint.ink.copy(alpha = 0.5f)
                                    else -> tint.ink
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                            if (working > 0) Text("$working " + labels.statusLabel(HiveCellStatus.Busy),
                                color = tint.honey, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                            if (waits) Box(Modifier.size(6.dp).background(tint.accent, CircleShape))
                        }
                    }
                }
            }
            for ((id, signal) in motion.captions) {
                val origin = layout.cells[id] ?: continue
                val center = hiveWorldToScreen(origin, viewport)
                val width = min(172f, widthDp - 8f).coerceAtLeast(1f)
                val x = (center.x - width / 2).coerceIn(0f, max(0f, widthDp - width))
                val reach = layout.radius * viewport.scale + 4
                val y = if (center.y > reach + 36f) center.y - reach - 36 else center.y + reach
                Text(signal.text, Modifier.offset(x.dp, y.dp).size(width.dp, 36.dp)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.medium)
                    .padding(horizontal = 8.dp, vertical = 6.dp).testTag("hive-caption-$id"),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
internal fun HiveDeviceIcon(phone: Boolean, scale: Int, color: Color) {
    Canvas(Modifier.size(scale.dp)) {
        val u = size.width / 24
        val line = Stroke(2 * u, cap = StrokeCap.Round)
        if (phone) {
            drawRoundRect(color, Offset(6 * u, 2 * u), Size(12 * u, 20 * u), CornerRadius(2 * u), style = line)
            drawCircle(color, 1.2f * u, Offset(12 * u, 18 * u))
        } else {
            drawRoundRect(color, Offset(2 * u, 4 * u), Size(20 * u, 13 * u), CornerRadius(2 * u), style = line)
            drawLine(color, Offset(12 * u, 17 * u), Offset(12 * u, 21 * u), 2 * u)
            drawLine(color, Offset(7 * u, 21 * u), Offset(17 * u, 21 * u), 2 * u)
        }
    }
}

private fun DrawScope.drawHiveBackground(
    layout: HiveCanvasLayout,
    tint: HiveCanvasTint,
    innerHexPath: Path,
    linkPaths: List<Path>,
    linkSpecs: List<HiveCanvasLink>,
) {
    // 1. Soft radial nest glows behind each device cluster.
    val glowStops = listOf(
        tint.honey.copy(alpha = if (tint.dark) 0.13f else 0.17f),
        tint.honey.copy(alpha = if (tint.dark) 0.05f else 0.07f),
        tint.honey.copy(alpha = 0f),
    )
    for (nest in layout.nests) {
        val center = Offset(nest.at.x, nest.at.y)
        drawCircle(
            brush = Brush.radialGradient(
                colors = glowStops,
                center = center,
                radius = max(1f, nest.reach),
            ),
            radius = nest.reach,
            center = center,
        )
    }

    // 2. Fading empty honeycomb ghost cells.
    val ghostStroke = Stroke(width = 1f)
    for (ghost in layout.ghosts) {
        val alpha = ghost.fade * if (tint.dark) 0.085f else 0.11f
        if (alpha <= 0.01f) continue
        withTransform({ translate(left = ghost.at.x, top = ghost.at.y) }) {
            drawPath(
                path = innerHexPath,
                color = tint.ghost.copy(alpha = alpha),
                style = ghostStroke,
            )
        }
    }

    // 3. Inter-device rounded paths along honeycomb gaps.
    val baseLinkStroke = Stroke(width = 2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val activeLinkStroke = Stroke(width = 2.6f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    for (i in linkPaths.indices) {
        val active = linkSpecs.getOrNull(i)?.active == true
        drawPath(
            path = linkPaths[i],
            color = if (active) {
                tint.honey.copy(alpha = if (tint.dark) 0.65f else 0.72f)
            } else {
                tint.ghost.copy(alpha = if (tint.dark) 0.22f else 0.24f)
            },
            style = if (active) activeLinkStroke else baseLinkStroke,
        )
    }
}

private fun DrawScope.drawHivePulses(
    layout: HiveCanvasLayout,
    pulses: List<HiveCanvasPulse>,
    tint: HiveCanvasTint,
    ask: Boolean = false,
) {
    val ink = if (ask) tint.accent else tint.honey
    val tailStroke = Stroke(width = 3f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    for (pulse in pulses) {
        val path = layout.route(pulse.fromCellId, pulse.toCellId)
        val total = path.length
        if (total <= 0.5f) continue
        val p = pulse.progress.coerceIn(0f, 1f)
        val headDist = p * total
        val tailDist = max(0f, headDist - min(total * 0.2f, 28f))
        val segment = path.slice(tailDist, headDist)
        if (segment.size >= 2) {
            drawPath(
                path = buildPolylinePath(segment),
                color = ink.copy(alpha = 0.55f),
                style = tailStroke,
            )
        }
        val head = path.at(headDist)
        drawCircle(
            color = ink,
            radius = 4.2f,
            center = Offset(head.x, head.y),
        )
    }
}

private fun DrawScope.drawHiveCells(
    layout: HiveCanvasLayout,
    cellById: Map<String, HiveCanvasCell>,
    selectedCellId: String?,
    mates: Set<String>,
    tint: HiveCanvasTint,
    outerHexPath: Path,
    innerHexPath: Path,
    dashedEffect: PathEffect,
) {
    val r = layout.radius
    val focusActive = selectedCellId != null

    for ((cellId, center) in layout.cells) {
        val cell = cellById[cellId] ?: continue
        val isSelected = cellId == selectedCellId
        val isMate = cellId in mates
        val dimAlpha = if (focusActive && !isSelected && !isMate) 0.52f else 1f

        withTransform({ translate(left = center.x, top = center.y) }) {
            // Soft vector drop shadow (avoids hardware-canvas BlurMaskFilter limitations).
            withTransform({ translate(left = 0f, top = 3f) }) {
                drawPath(
                    path = innerHexPath,
                    color = tint.shadow.copy(alpha = tint.shadow.alpha * 0.65f * dimAlpha),
                )
            }

            // Outer recessed plate.
            drawPath(
                path = outerHexPath,
                color = tint.plate.copy(alpha = tint.plate.alpha * dimAlpha),
            )

            // Main occupied hexagon surface.
            val fillColor = when {
                cell.status == HiveCellStatus.Offline -> tint.cell.copy(alpha = 0.45f * dimAlpha)
                isSelected -> lerp(tint.cell, tint.accent, 0.14f).copy(alpha = tint.cell.alpha)
                cell.status == HiveCellStatus.Busy -> lerp(tint.cell, tint.honey, 0.1f).copy(alpha = dimAlpha)
                cell.status == HiveCellStatus.Waiting -> lerp(tint.cell, tint.accent, 0.1f).copy(alpha = dimAlpha)
                else -> tint.cell.copy(alpha = tint.cell.alpha * dimAlpha)
            }
            drawPath(path = innerHexPath, color = fillColor)

            // Progress fill arc for active work.
            val progress = cell.progress.coerceIn(0f, 1f)
            if (cell.status == HiveCellStatus.Busy && progress > 0f) {
                val ringRadius = max(4f, r - 6f)
                drawArc(
                    color = tint.honey.copy(alpha = 0.85f * dimAlpha),
                    startAngle = -90f,
                    sweepAngle = 360f * progress,
                    useCenter = false,
                    topLeft = Offset(-ringRadius, -ringRadius),
                    size = androidx.compose.ui.geometry.Size(ringRadius * 2f, ringRadius * 2f),
                    style = Stroke(width = 2.5f, cap = StrokeCap.Round),
                )
            }

            // Cell rim / selection / offline stroke.
            val rimColor = when {
                isSelected -> tint.accent
                cell.status == HiveCellStatus.Waiting -> tint.accent.copy(alpha = 0.9f * dimAlpha)
                cell.status == HiveCellStatus.Busy -> tint.honey.copy(alpha = 0.85f * dimAlpha)
                cell.status == HiveCellStatus.Asked -> tint.honey.copy(alpha = 0.65f * dimAlpha)
                else -> tint.rim.copy(alpha = tint.rim.alpha * dimAlpha)
            }
            drawPath(
                path = innerHexPath,
                color = rimColor,
                style = Stroke(
                    width = if (isSelected) 2.2f else 1.2f,
                    pathEffect = if (cell.status == HiveCellStatus.Offline) dashedEffect else null,
                ),
            )

            // Corner status indicator dot (waiting / asked).
            when (cell.status) {
                HiveCellStatus.Waiting -> {
                    val dotAngle = -30.0 * (PI / 180.0)
                    val dotDist = max(4f, r - 7f)
                    drawCircle(
                        color = tint.accent,
                        radius = 4.2f,
                        center = Offset(
                            (cos(dotAngle) * dotDist).toFloat(),
                            (sin(dotAngle) * dotDist).toFloat(),
                        ),
                    )
                }
                HiveCellStatus.Asked -> {
                    for (k in -1..1) {
                        drawCircle(
                            color = tint.honey.copy(alpha = 0.9f * dimAlpha),
                            radius = 1.9f,
                            center = Offset(k * 5.2f, max(5f, r * 0.42f)),
                        )
                    }
                }
                else -> Unit
            }
        }
    }
}

private fun buildHexagonPath(radius: Float, soft: Float): Path {
    val curve = HiveCanvasLayout.roundedCorners(radius, soft)
    return Path().apply {
        for (i in curve.indices step 6) {
            if (i == 0) moveTo(curve[i], curve[i + 1]) else lineTo(curve[i], curve[i + 1])
            quadraticTo(curve[i + 2], curve[i + 3], curve[i + 4], curve[i + 5])
        }
        close()
    }
}

private fun buildPolylinePath(points: List<HivePoint>): Path = Path().apply {
    if (points.isEmpty()) return@apply
    moveTo(points[0].x, points[0].y)
    for (i in 1 until points.size) {
        lineTo(points[i].x, points[i].y)
    }
}
