package com.repvitals

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch

/** A short look at what the app can do. */
internal object Tour {
    /** [tab]: the screen the page is about, for its button. */
    class Page(val title: String, val text: String, val points: List<String>, val button: String, val tab: Int, val page: BandPage? = null)

    fun pages(ai: String) = listOf(
        Page("Your band, without NoiseFit in between", "BandVitals reads your Noise REP directly over Bluetooth.", listOf("Set the band up in NoiseFit once, then connect it in the Band tab.", "Close NoiseFit while this app reads. Only one app can use the band at a time."), "Open Band", 4),
        Page("Recovery and sleep", "Each morning you see how rested you are, and why.", listOf("Recovery needs some days first, to learn what is usual for you.", "Naps count too. After 6 pm they count for tomorrow."), "Open Sleep", 1),
        Page("Activity and gym mode", "Steps, effort and your live heart rate.", listOf("Gym mode counts sets and tells you when your pulse is calm enough for the next one.", "When the band is off, your phone can fill in the steps if you allow it."), "Open Activity", 2),
        Page("Journal and reminders", "Tap what was part of your day, such as late coffee.", listOf("After five nights with it and five without, you see how your sleep score differs.", "In the evening the app can remind you to wind down or to charge the band."), "Open Today", 0),
        Page("AI on your phone", ai, listOf("AI only rewrites the daily note. Scores never use it.", "You can change the model or switch AI off at any time."), "Open AI settings", 4, BandPage.AI),
        Page("Only the permissions it needs", "Bluetooth is for reading your band. The others are your choice.", listOf("Notifications: your daily note and reminders.", "Physical activity: phone steps while the band is off.", "Health Connect: reads what other health apps saved there."), "See them all", 4, BandPage.PRIVACY),
        Page("Your data stays yours", "All of it is on this phone. The app never sends it anywhere and needs no account.", listOf("Save a backup in the Band tab, with a password if you like, so a lost phone doesn't mean lost data.", "Check for updates there too. That is the only thing the app uses the internet for.", "Scores are estimates, not medical advice."), "Open Band", 4))

    /** What the AI page says about this phone. */
    internal fun ai(nano: Nano, model: String?, fits: Boolean) = when {
        nano == Nano.HERE -> "Your phone has Gemini Nano built in, so there is nothing to download."
        nano == Nano.LATER -> "Your phone offers Gemini Nano and downloads it by itself when a note is first written."
        model != null -> "$model is on this phone and can write your daily note."
        nano == Nano.CHECKING -> "Looking for a model on this phone…"
        fits -> "No AI model is downloaded yet. Everything works without one. If you want one, the app shows which model suits this phone."
        else -> "This phone has too little memory for an AI model. The app writes your daily note itself, and everything else works the same."
    }
}

/** On Today until you take the tour or say no. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TourCard(vm: MainViewModel) {
    if (vm.toured) return
    Panel("New here?") {
        Note("A one-minute look at what the app can do, and which AI suits this phone.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { MainButton("Take the tour") { vm.touring = true }; QuietButton("No thanks") { vm.endTour() } }
    }
}

@Composable
internal fun TourPages(vm: MainViewModel, close: () -> Unit) {
    val c = LocalContext.current; val nano = rememberNano(); val fits = remember { Model.fitting(Phone.of(c)).isNotEmpty() }
    val pages = Tour.pages(Tour.ai(nano, vm.modelName, fits))
    Dialog(close, DialogProperties(usePlatformDefaultWidth = false)) {
        val at = rememberPagerState { pages.size }; val go = rememberCoroutineScope()
        Column(Modifier.fillMaxSize().background(Paper).systemBarsPadding().padding(vertical = 16.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp).semantics { stateDescription = "Page ${at.currentPage + 1} of ${pages.size}" }, Arrangement.spacedBy(6.dp)) {
                pages.indices.forEach { i -> Box(Modifier.weight(1f).height(4.dp).background(if (i <= at.currentPage) Signal else Rule, CircleShape)) } }
            HorizontalPager(at, Modifier.weight(1f)) { n -> val p = pages[n]
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Spacer(Modifier.height(24.dp))
                    Text(p.title, Modifier.semantics { heading() }, style = display(36, weight = 500, dots = false))
                    Text(p.text, style = body(20, Ink))
                    p.points.forEach { Text(it, style = body(17, Soft)) }
                    QuietButton(p.button) { close(); vm.show(p.tab, p.page) }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                QuietButton(if (at.currentPage == 0) "Close" else "Back") { if (at.currentPage == 0) close() else go.launch { at.animateScrollToPage(at.currentPage - 1) } }
                Spacer(Modifier.weight(1f))
                MainButton(if (at.currentPage == pages.size - 1) "Done" else "Next") { if (at.currentPage == pages.size - 1) close() else go.launch { at.animateScrollToPage(at.currentPage + 1) } }
            }
        }
    }
}
