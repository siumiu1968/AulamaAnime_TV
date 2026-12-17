package com.jing.sakura.compose.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerReturnMeshTest {
    @Test fun wholeFrameNarrowsFromTheBottomWithoutFoldingOrDrifting() {
        val mesh = PlayerReturnMesh()
        val rows = PlayerReturnMesh.ROWS
        val previous = mesh.vertices.copyOf()
        for (step in 0..100) {
            mesh.update(1920f, 1080f, step / 100f)
            val v = mesh.vertices
            for (row in 0..rows) {
                val i = 4 * row
                assertEquals(1920f, v[i] + v[i + 2], .001f)
                assertEquals(v[i + 1], v[i + 3], .001f)
                assertTrue(v[i] <= v[i + 2])
                assertTrue(v[i] >= previous[i] && v[i + 1] + .001f >= previous[i + 1])
                if (row > 0) assertTrue(v[i] >= v[i - 4] && v[i + 1] >= v[i - 3])
                if (step == 0) {
                    assertEquals(0f, v[i], .001f)
                    assertEquals(1080f * row / rows, v[i + 1], .001f)
                }
                if (step == 100) {
                    assertEquals(960f, v[i], .001f)
                    assertEquals(1080f, v[i + 1], .001f)
                }
            }
            if (step == 40) assertTrue(v[rows * 4] - v[0] > 400f)
            v.copyInto(previous)
        }
    }
}
