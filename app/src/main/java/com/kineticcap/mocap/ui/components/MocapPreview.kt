package com.kineticcap.mocap.ui.components

import android.content.Context
import android.view.ScaleGestureDetector
import androidx.camera.view.PreviewView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState

@Composable
fun rememberMocapPreview(
    context: Context,
    onPinch: (Float) -> Unit
): PreviewView {
    val pinch = rememberUpdatedState(onPinch)
    return remember {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
            clipChildren = true
            outlineProvider = android.view.ViewOutlineProvider.BOUNDS
            clipToOutline = true
            val detector = ScaleGestureDetector(
                context,
                object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    override fun onScale(detector: ScaleGestureDetector): Boolean {
                        pinch.value(detector.scaleFactor)
                        return true
                    }
                }
            )
            setOnTouchListener { _, event ->
                detector.onTouchEvent(event)
                true
            }
        }
    }
}
