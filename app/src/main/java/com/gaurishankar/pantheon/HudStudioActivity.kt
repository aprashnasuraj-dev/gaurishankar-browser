package com.gaurishankar.pantheon

import android.app.Activity
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Read-only local evidence studio. No remote control or game action surface is exposed. */
class HudStudioActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Pantheon Studio"
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
        }
        root.addView(TextView(this).apply {
            text = "STUDIO · read-only evidence workspace"
            textSize = 18f
        })
        root.addView(TextView(this).apply {
            text = intent.getStringExtra(EXTRA_SNAPSHOT).orEmpty().ifBlank { "No supplied snapshot." }.take(MAX_CHARS)
            setTextIsSelectable(true)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(Button(this).apply {
            text = "Close"
            setOnClickListener { finish() }
        })
        setContentView(ScrollView(this).apply { addView(root) })
    }

    companion object {
        const val EXTRA_SNAPSHOT = "pantheon_studio_snapshot"
        private const val MAX_CHARS = 96_000
    }
}
