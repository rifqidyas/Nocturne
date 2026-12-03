@file:Suppress("PackageDirectoryMismatch", "unused")

package androidx.compose.ui.res

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalDensity
import org.xml.sax.InputSource

/** `painterResource(R.drawable.x)`: the app's Android vector drawables, copied into desktop resources. */
@Composable
fun painterResource(id: Int): Painter {
    val density = LocalDensity.current
    val name = dev.spooteer.R.drawable.names.getValue(id)
    val vector = remember(id, density) {
        val stream = Thread.currentThread().contextClassLoader.getResourceAsStream("drawable/$name.xml")
            ?: error("Missing drawable $name")
        stream.use { loadXmlImageVector(InputSource(it), density) }
    }
    return rememberVectorPainter(vector)
}
