package app.orchard.tv.player

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import app.orchard.tv.fnos.rememberCover
import androidx.compose.ui.unit.dp
import androidx.media3.common.text.Cue
import app.orchard.tv.R
import app.orchard.tv.formatClock
import app.orchard.tv.ui.theme.Motion
import app.orchard.tv.ui.theme.Palette
import app.orchard.tv.ui.theme.Type

/** What the picture is doing, as the overlay draws it. */
enum class PlayerPhase { Loading, Playing, Buffering, Failed }

/** The video's rectangle on the canvas: the surface's own size, where the picture lives. */
@Immutable
data class VideoFrame(val width: Dp, val height: Dp)

/**
 * Everything the overlay draws, as values: the Activity owns the state, this file draws it. Marked
 * immutable so the bar and the panel are skipped when only the position they do not read changed.
 */
@Immutable
data class PlayerOverlayState(
    val phase: PlayerPhase,
    val title: String,
    val subtitleLine: String?,
    val positionMs: Long,
    val durationMs: Long,
    val notice: String?,
    val upNext: String?,
    val failure: String?,
    val canRetry: Boolean,
    /** A short line under the spinner: "Switching…", "Trying the software decoder". */
    val status: String?,
    /** The tab the panel shows, and whether the keys are down in its rows rather than on the tabs. */
    val tab: MenuKind,
    val panelFocused: Boolean,
    /** The tab's rows; never null while the controls are up. */
    val panel: PanelMenu,
    val menuIndex: Int,
    /** Which tile of a two-column panel is open, and whether the keys are on the tiles or its rows. */
    val sectionFocus: Int = 0,
    val onSections: Boolean = true,
    /** The picture is paused, so the circle in the tab row shows a play triangle. */
    val paused: Boolean = false,
    /** The plate the picture shows while the arrow keys are tapped: "▶ 30 s". Null when not seeking. */
    val seekHint: String? = null,
    /** The end screen: its buttons in the fnOS player's order, and the one the keys are on. */
    val endButtons: List<String> = emptyList(),
    val endFocus: Int = 0,
    val endNext: String? = null,
    /** A line under the end screen's title: "即将自动播放 …". */
    val endNote: String? = null,
    /** Where the credits start on the bar, 0 to 1; 0 when the NAS did not say. */
    val creditsFraction: Float = 0f,
)

/** How many lines of subtitles show at once, as the picture's own captions do. */
private const val SUBTITLE_LINES = 3

/**
 * The film's subtitles, drawn by the player itself from the cues ExoPlayer hands over: text near the
 * bottom of the picture, white on a black shadow, and any bitmap cues (PGS and the like) above the
 * text. Both stay inside [frame] — the rectangle the picture is fitted to — so they sit under the
 * film and not under the letterbox.
 *
 * Nothing is composed and nothing is drawn while there are no cues.
 */
@Composable
fun SubtitleLayer(cues: List<Cue>, frame: VideoFrame, modifier: Modifier = Modifier) {
    val lines = remember(cues) { cueLines(cues) }
    val bitmaps = remember(cues) { cues.mapNotNull { it.bitmap } }
    if (lines.isEmpty() && bitmaps.isEmpty()) return
    Column(
        modifier = modifier
            .size(frame.width, frame.height)
            .padding(bottom = frame.height * 0.05f),
        verticalArrangement = Arrangement.Bottom,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        bitmaps.forEach { bitmap ->
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.heightIn(max = frame.height * 0.25f).widthIn(max = frame.width * 0.9f),
            )
        }
        lines.forEach { line ->
            BasicText(
                line,
                style = SubtitleStyle,
                modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp),
            )
        }
    }
}

/**
 * The text of [cues] as lines: the last [SUBTITLE_LINES] of them, so a cue carrying a paragraph
 * shows its end rather than running off the picture.
 */
internal fun cueLines(cues: List<Cue>): List<String> = cues
    .asSequence()
    .mapNotNull { it.text?.toString() }
    .flatMap { it.split('\n').asSequence() }
    .map { it.trim() }
    .filter { it.isNotEmpty() }
    .toList()
    .takeLast(SUBTITLE_LINES)

/** Spinner, failure and the "up next" plate: what the film is doing, in the middle of the picture. */
@Composable
fun StatusLayer(state: PlayerOverlayState) {
    Box(Modifier.fillMaxSize()) {
        when (state.phase) {
            PlayerPhase.Loading -> if (state.upNext == null) BasicText(
                stringResource(R.string.fnos_loading), style = Type.Body.copy(color = Color.White),
                modifier = Modifier.align(Alignment.Center),
            )
            PlayerPhase.Buffering -> ProgressDot(Modifier.align(Alignment.Center))
            PlayerPhase.Failed -> Failure(state, Modifier.align(Alignment.Center))
            PlayerPhase.Playing -> Unit
        }
        state.status?.let {
            BasicText(
                it, style = Type.Callout.copy(color = Color.White),
                modifier = Modifier.align(Alignment.Center).padding(top = 72.dp),
            )
        }
        state.upNext?.let {
            Column(
                Modifier.align(Alignment.Center)
                    .background(Palette.Glass, RoundedCornerShape(16.dp))
                    .padding(horizontal = 30.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ProgressDot()
                Spacer(Modifier.height(16.dp))
                BasicText(stringResource(R.string.player_up_next, it), style = Type.Title.copy(color = Color.White))
            }
        }
        // The seek plate sits outside the bar: tapping right must move the picture and say how far
        // without raising the button row, or the next tap would navigate instead of seeking again.
        state.seekHint?.let {
            BasicText(
                it,
                style = Type.Headline.copy(color = Color.White),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 48.dp, top = 34.dp)
                    .background(Palette.Glass, RoundedCornerShape(12.dp))
                    .padding(horizontal = 20.dp, vertical = 10.dp),
            )
        }
    }
}

/**
 * The controls, in the fnOS player's own shape: a tab row across the panel's top, the tab's content
 * under it on a 50% black plate, the round play/pause circle over the row's middle, and the
 * progress line along the bottom edge. Drawn only while the controls are up.
 */
@Composable
fun ControlBar(state: PlayerOverlayState, onSeek: (Float) -> Unit) {
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().align(Alignment.BottomCenter)) {
            // The official order, top to bottom: the episode line, the title, the progress line, the
            // clock, the tabs — and the plate under the tabs. Opening a tab grows the plate up from
            // the bottom edge (444dp on the official canvas, 222dp here) while the title block fades
            // out under it, both over 300 ms on a decelerating curve (C2720yQ.a in the APK).
            val open by animateFloatAsState(
                if (state.panelFocused) 1f else 0f,
                animationSpec = tween(300, easing = Motion.EaseOut), label = "plate",
            )
            Box(Modifier.alpha(1f - open)) {
                Column {
                    TitleBlock(state.subtitleLine, state.title)
                    Progress(state, onSeek)
                    Clock(state)
                }
            }
            TabRow(state.tab, panelFocused = state.panelFocused)
            if (open > 0f) {
                Box(Modifier.height(222.dp * open).clipToBounds()) {
                    Panel(state.panel, state.menuIndex, state.panelFocused, state.sectionFocus, state.onSections)
                }
            }
        }
        // The official player keeps its play/pause circle in the middle of the screen over
        // everything else: a translucent dark disc with a white triangle or pause pair.
        PlayCircle(state.paused, Modifier.align(Alignment.Center))
        state.notice?.let {
            BasicText(
                stringResource(R.string.fnos_resumed, it), style = Type.Headline.copy(color = Color.White),
                modifier = Modifier.align(Alignment.TopStart).padding(start = 48.dp, top = 34.dp),
            )
        }
    }
}

/**
 * The end screen the fnOS player shows with 自动连播 off: 播放结束, the next episode if there is
 * one, and the buttons 下一集 / 重新播放 / 退出播放 with the focused one in white.
 */
@Composable
fun EndScreen(state: PlayerOverlayState) {
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f)), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            BasicText(
                stringResource(R.string.player_end_title),
                style = Type.Title.copy(color = Color.White),
            )
            state.endNext?.let {
                Spacer(Modifier.height(10.dp))
                BasicText(it, style = Type.Body.copy(color = Color.White.copy(alpha = 0.75f)))
            }
            state.endNote?.let {
                Spacer(Modifier.height(10.dp))
                BasicText(it, style = Type.Body.copy(color = Color.White.copy(alpha = 0.8f)))
            }
            Spacer(Modifier.height(28.dp))
            state.endButtons.forEachIndexed { index, label ->
                val on = index == state.endFocus
                Box(
                    Modifier
                        .widthIn(min = 220.dp)
                        .height(48.dp)
                        .padding(bottom = 10.dp)
                        .background(if (on) Color.White else Color.White.copy(alpha = 0.16f), RoundedCornerShape(24.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(
                        label,
                        style = Type.Headline.copy(color = if (on) Color.Black else Color.White),
                    )
                }
            }
        }
    }
}

/** The tabs across the top of the panel: plain labels, the focused one a white pill. */
@Composable
private fun TabRow(tab: MenuKind, panelFocused: Boolean) {
    // The official row fills the width: the labels sit at even intervals from edge to edge (the
    // photos put 选集 near x=125 and 弹幕 near x=790 on a 960 wide canvas).
    Box(Modifier.fillMaxWidth().height(56.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MenuKind.entries.filter { it.onBar }.forEach { kind ->
                val focused = kind == tab && !panelFocused
                Box(
                    Modifier
                        .widthIn(min = 90.dp)
                        .height(32.dp)
                        .background(if (focused) Color.White else Color.Transparent, RoundedCornerShape(15.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(
                        stringResource(kind.label),
                        style = Type.Headline.copy(
                            color = if (focused) Color.Black else Color.White,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                        ),
                    )
                }
            }
        }
    }
}

/** The circle the fnOS player puts in the middle of its tabs: a play triangle or a pause pair. */
@Composable
private fun PlayCircle(paused: Boolean, modifier: Modifier = Modifier) {
    // The official disc: translucent black with the icon in white, 84dp across (the photos put it
    // near a twelfth of the screen width).
    Canvas(modifier.size(84.dp)) {
        drawCircle(Color.Black.copy(alpha = 0.38f))
        val c = Offset(size.width / 2, size.height / 2)
        val light = Color.White.copy(alpha = 0.95f)
        if (paused) {
            val w = size.width * 0.075f
            val h = size.height * 0.30f
            drawRect(light, Offset(c.x - w * 1.7f, c.y - h / 2), Size(w, h))
            drawRect(light, Offset(c.x + w * 0.7f, c.y - h / 2), Size(w, h))
        } else {
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(c.x - size.width * 0.08f, c.y - size.height * 0.15f)
                lineTo(c.x + size.width * 0.15f, c.y)
                lineTo(c.x - size.width * 0.08f, c.y + size.height * 0.15f)
                close()
            }
            drawPath(path, light)
        }
    }
}

/**
 * The official progress line: a thick translucent track across the screen, the played part solid
 * white, a round white thumb where the picture is, and a small dot where the credits begin.
 */
@Composable
private fun Progress(state: PlayerOverlayState, onSeek: (Float) -> Unit) {
    Canvas(
        Modifier.fillMaxWidth().height(26.dp).padding(horizontal = 31.dp)
            .pointerInput(onSeek, state.durationMs) {
                detectTapGestures { offset ->
                    if (size.width > 0) onSeek((offset.x / size.width).coerceIn(0f, 1f))
                }
            },
    ) {
        val cy = size.height / 2
        val progress =
            if (state.durationMs > 0) (state.positionMs.toFloat() / state.durationMs).coerceIn(0f, 1f) else 0f
        val thick = 7.dp.toPx()
        drawLine(
            Color.White.copy(alpha = 0.45f), Offset(0f, cy), Offset(size.width, cy), thick, StrokeCap.Round,
        )
        if (progress > 0f) {
            drawLine(
                Color.White.copy(alpha = 0.92f), Offset(0f, cy), Offset(size.width * progress, cy), thick,
                StrokeCap.Round,
            )
        }
        // The thumb the official bar carries at the playhead.
        drawCircle(Color.White, 12.dp.toPx(), Offset(size.width * progress, cy))
        // The credits mark, when the NAS said where they start.
        if (state.creditsFraction > 0f) {
            drawCircle(Color.White.copy(alpha = 0.75f), 3.5f.dp.toPx(), Offset(size.width * state.creditsFraction, cy))
        }
    }
}

/** The clock under the bar, left-aligned as the official player writes it: 00:10 / 01:53:55. */
@Composable
private fun Clock(state: PlayerOverlayState) {
    BasicText(
        "${formatClock(state.positionMs)} / ${formatClock(state.durationMs)}",
        style = Type.Caption.copy(color = Color.White.copy(alpha = 0.85f)),
        modifier = Modifier.padding(start = 31.dp, top = 2.dp, bottom = 2.dp),
    )
}

/** The episode line and the show's title above the bar, as the official player writes them. */
@Composable
private fun TitleBlock(subtitle: String?, title: String) {
    Column(Modifier.padding(start = 31.dp, bottom = 8.dp)) {
        subtitle?.takeIf { it.isNotBlank() }?.let {
            BasicText(
                it, style = Type.Caption.copy(color = Color.White.copy(alpha = 0.8f)),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (title.isNotBlank()) {
            BasicText(
                title,
                style = Type.Headline.copy(
                    color = Color.White, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                ),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * The open tab on the 50% black plate. Rows are the official 92dp tall with 24dp of padding inside
 * a 1150dp list, at 1920: halved, 46dp rows, 12dp padding, 575dp wide. The tabs the fnOS player
 * splits in two (字幕, 设置) draw a 200dp column of tiles on the left — its 400x80dp tiles with 8dp
 * between them, halved — and the open tile's rows on the right.
 */
@Composable
private fun Panel(
    menu: PanelMenu,
    focused: Int,
    focusedHere: Boolean,
    sectionFocus: Int,
    onSections: Boolean,
) {
    // The official plate is 444dp tall on its 1920 canvas — 222dp here — and keeps that height
    // whichever tab is open (the owner: 切换的时候高度是不会切换的). It is dark enough to hide the
    // picture and the subtitles under it, which is why the bar and the title vanish behind it.
    Column(
        Modifier.fillMaxWidth()
            .height(222.dp)
            .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.72f), Color.Black.copy(alpha = 0.94f))))
            .padding(horizontal = 40.dp, vertical = 16.dp),
    ) {
        menu.note?.let {
            BasicText(
                it, style = Type.Caption.copy(color = Palette.Orange),
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
        val cards = menu.cards
        if (cards != null && menu.grid) {
            CardRow(cards, focused, focusedHere, menu.host, menu.token)
        } else if (menu.sections.isEmpty()) {
            Rows(menu.entries, focused, focusedHere)
        } else {
            Row {
                Column(Modifier.width(200.dp)) {
                    menu.sections.forEachIndexed { index, section ->
                        val on = onSections && index == sectionFocus
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(40.dp)
                                .padding(bottom = 4.dp)
                                .background(if (on) Color.White else Color.Transparent, RoundedCornerShape(9.dp))
                                .padding(horizontal = 18.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            BasicText(
                                section.label,
                                style = Type.Body.copy(
                                    color = when {
                                        on -> Color.Black
                                        !section.enabled -> Palette.TertiaryLabel
                                        else -> Color.White
                                    },
                                ),
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Spacer(Modifier.width(20.dp))
                Column {
                    Rows(menu.sections.getOrNull(sectionFocus)?.entries.orEmpty(), focused, focusedHere && !onSections)
                }
            }
        }
    }
}

/**
 * 选集 as the official player draws it: 共 N over a row of stills, each with its title under it (blue
 * for the episode playing) and its running time under that. Four fit; the window follows the focus.
 * The two marks at the right end switch the list between this row and plain rows.
 */
@Composable
private fun CardRow(
    cards: List<EpisodeCard>,
    focused: Int,
    focusedHere: Boolean,
    host: String,
    token: String?,
) {
    Box(Modifier.fillMaxWidth()) {
        Column {
            BasicText(
                stringResource(R.string.player_episodes_count, cards.size),
                style = Type.Caption.copy(color = Color.White.copy(alpha = 0.75f)),
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                panelWindow(cards.size, focused).forEach { index ->
                    val card = cards[index]
                    val on = focusedHere && index == focused
                    Column(Modifier.width(180.dp)) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(101.dp)
                                .background(Color.White.copy(alpha = 0.10f), RoundedCornerShape(6.dp)),
                        ) {
                            rememberCover(host, card.poster, 320, token)?.let {
                                Image(
                                    it, contentDescription = null, contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(6.dp)),
                                )
                            }
                            if (on) {
                                Box(
                                    Modifier.fillMaxSize()
                                        .border(3.dp, Color.White, RoundedCornerShape(6.dp)),
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        BasicText(
                            card.label,
                            style = Type.Caption.copy(
                                color = if (card.current) EpisodeBlue else Color.White,
                            ),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        if (card.duration.isNotEmpty()) {
                            BasicText(
                                card.duration,
                                style = Type.Caption.copy(color = Color.White.copy(alpha = 0.55f)),
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
        // The official marks: a list on the left, a grid on the right, the one in use brighter.
        Row(
            Modifier.align(Alignment.TopEnd),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ViewMark(list = true, on = false)
            ViewMark(list = false, on = true)
        }
    }
}

/** The blue the official player writes the episode playing in. */
private val EpisodeBlue = Color(0xFF4C8DFF)

/** One of the two 选集 view marks: three lines for the list, four squares for the grid. */
@Composable
private fun ViewMark(list: Boolean, on: Boolean) {
    val tint = if (on) Color.White else Color.White.copy(alpha = 0.45f)
    Canvas(Modifier.size(16.dp)) {
        if (list) {
            repeat(3) { i ->
                drawRect(
                    tint, Offset(0f, size.height * (0.15f + 0.3f * i)),
                    Size(size.width, size.height * 0.12f),
                )
            }
        } else {
            val w = size.width * 0.42f
            val h = size.height * 0.42f
            listOf(Offset(0f, 0f), Offset(w * 1.38f, 0f), Offset(0f, h * 1.38f), Offset(w * 1.38f, h * 1.38f))
                .forEach { drawRect(tint, it, Size(w, h)) }
        }
    }
}
/** One column of rows: the check for what is playing, the label, and the value at the right end. */
@Composable
private fun Rows(entries: List<MenuEntry>, focused: Int, focusedHere: Boolean) {
    panelWindow(entries.size, focused).forEach { index ->
        val entry = entries[index]
        val on = focusedHere && index == focused
        Row(
            Modifier
                .width(575.dp)
                .height(46.dp)
                .background(if (on) Color.White else Color.Transparent, RoundedCornerShape(9.dp))
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(
                if (entry.current) "✓" else "",
                style = Type.Body.copy(color = if (on) Color.Black else Color.White),
                modifier = Modifier.width(20.dp),
            )
            BasicText(
                entry.label,
                style = Type.Body.copy(color = entryColor(entry, on)),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            entry.value?.let {
                BasicText(
                    it,
                    style = Type.Caption.copy(
                        color = if (on) Color.Black.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.55f),
                    ),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun entryColor(entry: MenuEntry, focused: Boolean): Color = when {
    focused -> Color.Black
    !entry.enabled -> Palette.TertiaryLabel
    entry.current -> Color.White
    else -> Color.White.copy(alpha = 0.85f)
}

@Composable
private fun Failure(state: PlayerOverlayState, modifier: Modifier) {
    Column(
        modifier
            .widthIn(max = 620.dp)
            .background(Palette.Glass, RoundedCornerShape(16.dp))
            .padding(horizontal = 40.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BasicText(
            state.failure ?: stringResource(R.string.fnos_offline),
            style = Type.Title.copy(color = Color.White, textAlign = TextAlign.Center),
            modifier = Modifier.fillMaxWidth(),
        )
        if (state.canRetry) {
            Spacer(Modifier.height(22.dp))
            BasicText(
                stringResource(R.string.player_retry), style = Type.Headline.copy(color = Palette.OnFocus),
                modifier = Modifier
                    .background(Palette.Focus, RoundedCornerShape(11.dp))
                    .padding(horizontal = 24.dp, vertical = 10.dp),
            )
        }
    }
}

@Composable
private fun ProgressDot(modifier: Modifier = Modifier) {
    val spin = rememberInfiniteTransition("spinner")
        .animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = Motion.EaseInOut)), "spinner angle")
    Canvas(modifier.size(26.dp)) {
        drawArc(
            Color.White.copy(alpha = 0.85f), spin.value, 260f, false,
            Offset.Zero, Size(size.width, size.height), style = Stroke(3.dp.toPx(), cap = StrokeCap.Round),
        )
    }
}

/** The subtitles' look: white, centred, with a shadow that holds over any picture. */
private val SubtitleStyle: TextStyle = Type.Title.copy(
    color = Color.White,
    textAlign = TextAlign.Center,
    shadow = Shadow(Color.Black, Offset(1.5f, 1.5f), 6f),
)