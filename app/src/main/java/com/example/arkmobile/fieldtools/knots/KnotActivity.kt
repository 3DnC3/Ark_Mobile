package com.example.arkmobile.fieldtools.knots

import android.os.Bundle
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.activity.compose.BackHandler
import com.example.arkmobile.R
import com.example.arkmobile.fieldtools.FieldToolActivity
import com.example.arkmobile.fieldtools.FieldToolScaffold

class KnotActivity : FieldToolActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setToolContent {
            var selected by rememberSaveable { mutableStateOf<String?>(null) }
            BackHandler(enabled = selected != null) { selected = null }
            val knot = selected?.let { KnotCatalog.byId(it) }
            FieldToolScaffold(
                title = knot?.name ?: "Knot Reference",
                onBack = { if (knot != null) selected = null else finish() }
            ) { padding ->
                if (knot == null) KnotList(Modifier.padding(padding)) { selected = it }
                else KnotDetail(knot, Modifier.padding(padding))
            }
        }
    }
}

@Composable
private fun KnotList(modifier: Modifier, onOpen: (String) -> Unit) {
    LazyColumn(modifier.fillMaxSize()) {
        item {
            Text(
                KnotCatalog.BANNER,
                modifier = Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        items(KnotCatalog.knots, key = { it.id }) { knot ->
            ListItem(
                headlineContent = { Text(knot.name, fontWeight = FontWeight.Bold) },
                supportingContent = { Text(knot.uses, maxLines = 2) },
                trailingContent = {
                    if (knot.altNames.isNotEmpty()) {
                        Text(knot.altNames, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                },
                modifier = Modifier.clickable { onOpen(knot.id) },
            )
            HorizontalDivider()
        }
    }
}

@Composable
private fun KnotDetail(knot: Knot, modifier: Modifier) {
    var currentStep by rememberSaveable { mutableIntStateOf(0) }

    LazyColumn(modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Text(
                "Not for life-critical climbing, rescue, or fall arrest.",
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 12.dp),
                fontWeight = FontWeight.Bold,
            )
            knot.extraCaution?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 6.dp))
            }

            // Completed Knot Overview Card
            Text("Completed Knot", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
            Card(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Column(Modifier.padding(12.dp)) {
                    KnotSketch(knot.art, Modifier.fillMaxWidth().height(180.dp))
                    if (knot.altNames.isNotEmpty()) {
                        Text("Also known as: ${knot.altNames}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }

            // Step-by-Step Visual Viewer
            Text("Step-by-Step Instructions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 12.dp))

            val stepArt = if (currentStep < knot.stepArts.size) knot.stepArts[currentStep] else knot.art

            Card(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "Step ${currentStep + 1} of ${knot.steps.size}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(6.dp))
                    KnotSketch(stepArt, Modifier.fillMaxWidth().height(180.dp))
                    Spacer(Modifier.height(8.dp))
                    Text(
                        knot.steps[currentStep],
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Button(
                            onClick = { if (currentStep > 0) currentStep-- },
                            enabled = currentStep > 0
                        ) {
                            Text("Previous")
                        }
                        Button(
                            onClick = { if (currentStep < knot.steps.size - 1) currentStep++ },
                            enabled = currentStep < knot.steps.size - 1
                        ) {
                            Text("Next")
                        }
                    }
                }
            }

            Section("Primary Uses", knot.uses)
            Section("Strengths", knot.strengths)
            Section("Limitations & Warnings", knot.limits)
            Section("How to Dress & Tighten", knot.dressing)
            Section("Final Inspection", knot.inspection)
            Section("How to Untie", knot.untying)

            Text(
                "Practice with scrap cord and a light load before you depend on the knot.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 16.dp, bottom = 28.dp),
            )
        }
    }
}

@Composable
private fun Section(title: String, body: String) {
    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
    Text(body, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 2.dp))
}

@Composable
private fun KnotSketch(art: KnotArt, modifier: Modifier) {
    val ink = colorResource(R.color.amber_accent)
    val workingInk = colorResource(R.color.field_green)
    val halo = colorResource(R.color.card_bg)
    val postColor = colorResource(R.color.card_stroke)
    Canvas(modifier) {
        art.post?.let { post ->
            drawRoundRect(
                color = postColor,
                topLeft = Offset(post.x * size.width, post.y * size.height),
                size = androidx.compose.ui.geometry.Size(post.w * size.width, post.h * size.height),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(8f, 8f),
            )
        }
        art.strands.forEach { strand ->
            val path = Path()
            strand.pts.forEachIndexed { index, point ->
                val at = Offset(point.first * size.width, point.second * size.height)
                if (index == 0) path.moveTo(at.x, at.y) else path.lineTo(at.x, at.y)
            }
            if (strand.over) {
                drawPath(path, halo, style = Stroke(width = 16f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            val strandColor = if (strand.isWorkingEnd) workingInk else ink
            drawPath(path, strandColor, style = Stroke(width = 7f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
