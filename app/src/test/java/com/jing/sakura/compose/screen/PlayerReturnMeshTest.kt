package com.jing.sakura.compose.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerReturnMeshTest {
    @Test fun wholeFrameNarrowsFromTheBottomWithoutFoldingOrDrifting() {
        val mesh = PlayerReturnMesh()
        val rows = PlayerReturnMesh.ROWS
        val columns = PlayerReturnMesh.COLUMNS
        val stride = (columns + 1) * 2
        val previous = mesh.vertices.copyOf()
        for (step in 0..100) {
            mesh.update(1920f, 1080f, step / 100f)
            val v = mesh.vertices
            for (row in 0..rows) for (col in 0..columns) {
                val i = stride * row + 2 * col
                val mirror = stride * row + 2 * (columns - col)
                assertEquals(1920f, v[i] + v[mirror], .001f)
                assertEquals(v[i + 1], v[mirror + 1], .001f)
                if (col > 0) assertTrue(v[i] >= v[i - 2])
                if (col <= columns / 2) assertTrue(v[i] + .001f >= previous[i])
                assertTrue(v[i + 1] + .001f >= previous[i + 1])
                if (row > 0) assertTrue(v[i + 1] >= v[i + 1 - stride])
                if (step == 0) {
                    assertEquals(1920f * col / columns, v[i], .001f)
                    assertEquals(1080f * row / rows, v[i + 1], .001f)
                }
                if (step == 100) {
                    assertEquals(960f, v[i], .001f)
                    assertEquals(1080f, v[i + 1], .001f)
                }
            }
            val top = 960f - v[0]
            val bottom = 960f - v[rows * stride]
            if (step == 40) assertTrue(top - bottom > 400f)
            // Keep the lower edge broad and ease out of the pinch near the end.
            if (step < 100) assertTrue(bottom >= top * (if (step >= 80) .6f else .3f))
            if (step == 80) assertTrue(v[1] > v[columns + 1])
            v.copyInto(previous)
        }
    }
}
