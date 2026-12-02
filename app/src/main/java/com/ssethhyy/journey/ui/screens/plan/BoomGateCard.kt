/*
 * Feature Module: Plan
 * File: BoomGateCard.kt
 * Description: On a journey, a card for each gated level crossing on the walk to a service: when trains (either way)
 * are likely to have the gates down as you get there, how long you'd wait, so how much earlier to leave, and a
 * footbridge or underpass nearby that avoids it. Nothing shows when the walk crosses no gated level crossing.
 */

package com.ssethhyy.journey.ui.screens.plan

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ssethhyy.journey.R
import com.ssethhyy.journey.appContainer
import com.ssethhyy.journey.data.infra.BoomGateAdvice
import com.ssethhyy.journey.data.infra.InfraKind
import com.ssethhyy.journey.data.infra.JourneyCrossings
import com.ssethhyy.journey.data.planner.Journey
import com.ssethhyy.journey.data.repository.AppSettings
import com.ssethhyy.journey.utils.DistanceFormatter
import com.ssethhyy.journey.utils.TimeFormatter

/** What the card says. Pure, so it can be tested. */
object BoomGateText {
    fun title(advice: BoomGateAdvice): String {
        val name = advice.crossing.name.takeIf { it.isNotBlank() }
        val what = if (advice.crossing.kind == InfraKind.PEDESTRIAN_CROSSING) "Gated crossing" else "Boom gates"
        return if (name != null) "$what at $name" else what
    }

    fun body(advice: BoomGateAdvice): String {
        val reach = TimeFormatter.clock(advice.reachAt)
        return when {
            advice.waitSeconds > 0 -> {
                val wait = minutesText(advice.waitSeconds)
                "Trains are likely to have the gates down as you get there, about $reach: allow $wait, or leave ${minutesText(advice.leaveEarlierSeconds)} earlier."
            }
            advice.closures.isNotEmpty() -> {
                val next = advice.closures.minByOrNull { kotlin.math.abs(java.time.Duration.between(it.start, advice.reachAt).seconds) }!!
                "You reach it about $reach. Gates may be down ${TimeFormatter.clock(next.start)} to ${TimeFormatter.clock(next.end)} for trains passing."
            }
            else -> "You reach it about $reach. No trains are due through it around then."
        }
    }

    fun alternative(advice: BoomGateAdvice): String? = advice.alternative?.let { (f, meters) ->
        val what = when (f.kind) {
            InfraKind.FOOTBRIDGE -> "a footbridge"
            InfraKind.UNDERPASS -> "an underpass"
            else -> "a road bridge"
        }
        "Or cross by $what ${DistanceFormatter.distance(meters)} away, with no gates."
    }

    private fun minutesText(seconds: Long): String {
        val minutes = ((seconds + 30) / 60).coerceAtLeast(1)
        return if (minutes == 1L) "about a minute" else "about $minutes minutes"
    }
}

@Composable
internal fun BoomGateCard(journey: Journey) {
    val container = LocalContext.current.appContainer
    val settings by container.settingsRepository.settings.collectAsState(initial = AppSettings())
    if (!settings.boomGates) return
    val advice by produceState<List<BoomGateAdvice>>(emptyList(), journey.id, journey.start) {
        val index = container.infrastructure.index()
        val onTheWay = JourneyCrossings.find(journey, index)
        value = onTheWay.mapNotNull { container.boomGates.advise(it.crossing, it.reachAt, index) }
    }
    if (advice.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        advice.forEach { BoomGateRow(it) }
    }
}

@Composable
private fun BoomGateRow(advice: BoomGateAdvice) {
    val waiting = advice.waitSeconds > 0
    val scheme = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = if (waiting) scheme.errorContainer else scheme.surfaceContainerHigh,
        contentColor = if (waiting) scheme.onErrorContainer else scheme.onSurface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.Top) {
            Box(Modifier.size(36.dp).background(Color(0xFFD32F2F), CircleShape), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_infra_level_crossing), null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
            androidx.compose.foundation.layout.Spacer(Modifier.width(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(BoomGateText.title(advice), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(BoomGateText.body(advice), style = MaterialTheme.typography.bodyMedium)
                BoomGateText.alternative(advice)?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = if (waiting) scheme.onErrorContainer else scheme.onSurfaceVariant)
                }
            }
        }
    }
}
