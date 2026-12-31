package space.linuxct.nothing.icongen

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.XmlResourceParser
import org.xmlpull.v1.XmlPullParser
import java.io.IOException

/** Compares installed launcher activities with the exact mappings in the installed pack. */
internal object IconPackCoverage {
    fun missingComponents(context: Context, installedComponents: Collection<String>): Set<String> {
        val resources = try {
            context.packageManager.getResourcesForApplication(IconPackAssembler.PACKAGE_NAME)
        } catch (error: PackageManager.NameNotFoundException) {
            throw IOException("The generated icon pack is not installed", error)
        }
        val resourceId = resources.getIdentifier("appfilter", "xml", IconPackAssembler.PACKAGE_NAME)
        if (resourceId == 0) throw IOException("The installed pack has no appfilter.xml")
        val generated = readGeneratedComponents(resources.getXml(resourceId))
        return missingFrom(installedComponents, generated)
    }

    internal fun missingFrom(installedComponents: Collection<String>, generatedComponents: Set<String>): Set<String> =
        installedComponents.filterTo(LinkedHashSet()) { it !in generatedComponents }

    internal fun readGeneratedComponents(parser: XmlResourceParser): Set<String> {
        val components = LinkedHashSet<String>()
        try {
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType != XmlPullParser.START_TAG || parser.name != "item") continue
                val encoded = parser.getAttributeValue(null, "component") ?: continue
                val drawable = parser.getAttributeValue(null, "drawable")
                if (drawable.isNullOrBlank()) continue
                val flattened = encoded.removePrefix("ComponentInfo{").removeSuffix("}")
                val component = ComponentName.unflattenFromString(flattened) ?: continue
                if (component.className.isNotBlank()) components.add(component.flattenToString())
            }
        } finally {
            parser.close()
        }
        return components
    }
}
