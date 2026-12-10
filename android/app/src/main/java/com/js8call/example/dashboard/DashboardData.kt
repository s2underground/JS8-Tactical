package com.js8call.example.dashboard

/**
 * What the mesh dashboard shows: only traffic that was on the air (heard by this station, or sent
 * by it), the Digest built from it, and stations placed by the grids they sent. Never the
 * operator's settings, drafts, outbox or queue. The operator's grid is the one set in Settings,
 * the same one heartbeats carry.
 */
data class DashboardData(
    val generatedMs: Long,
    val baseCall: String,
    val baseGrid: String?,
    val baseLat: Double?,
    val baseLon: Double?,
    val band: String?,
    /** The app is showing its built-in demo traffic, not the radio's. */
    val demo: Boolean = false,
    /** Newest first. */
    val traffic: List<Item>,
    val digest: DigestView?,
    val stations: List<StationView>,
    val links: List<LinkView>
) {
    /** One message: heard ([sent] false) or transmitted by this station. */
    data class Item(
        val id: String,
        val timeMs: Long,
        val from: String?,
        val to: String?,
        val text: String,
        val snr: Int?,
        val sent: Boolean,
        val complete: Boolean,
        val missingFrames: Int,
        val heartbeat: Boolean
    )

    data class StationView(
        val call: String,
        val grid: String,
        val lat: Double,
        val lon: Double,
        val lastHeardMs: Long,
        val snr: Int?,
        /** Placed from the licence database, not a grid the station sent. */
        val approx: Boolean,
        /** This station exchanged traffic with the base (base sent to it, or it sent to or heard the base). */
        val worked: Boolean,
        val bands: List<String>
    )

    /** Two other stations heard working each other. */
    data class LinkView(val a: String, val b: String, val snr: Int?, val confirmed: Boolean, val lastHeardMs: Long)

    data class DigestView(val headline: String, val tone: String, val window: String, val sections: List<SectionView>)

    data class SectionView(val title: String, val tone: String, val empty: String, val lines: List<LineView>)

    data class LineView(val text: String, val detail: String, val tone: String)

    fun toJson(): String {
        val j = JsonOut().beginObject()
        j.name("version").value(1)
        j.name("generatedMs").value(generatedMs)
        j.name("base").beginObject()
            .name("call").value(baseCall.take(MAX_CALL))
            .name("grid").value(baseGrid?.take(MAX_CALL))
            .name("lat").value(baseLat)
            .name("lon").value(baseLon)
            .name("band").value(band?.take(MAX_CALL))
            .name("demo").value(demo)
            .endObject()

        j.name("traffic").beginArray()
        traffic.take(MAX_TRAFFIC).forEach { m ->
            j.beginObject()
                .name("id").value(m.id.take(MAX_CALL))
                .name("timeMs").value(m.timeMs)
                .name("from").value(m.from?.take(MAX_CALL))
                .name("to").value(m.to?.take(MAX_CALL))
                .name("text").value(m.text.take(MAX_TEXT))
                .name("snr").value(m.snr)
                .name("sent").value(m.sent)
                .name("complete").value(m.complete)
                .name("missingFrames").value(m.missingFrames)
                .name("heartbeat").value(m.heartbeat)
                .endObject()
        }
        j.endArray()

        j.name("digest")
        if (digest == null) {
            j.value(null as String?)
        } else {
            j.beginObject()
                .name("headline").value(digest.headline.take(MAX_TEXT))
                .name("tone").value(digest.tone)
                .name("window").value(digest.window.take(MAX_TEXT))
                .name("sections").beginArray()
            digest.sections.take(MAX_SECTIONS).forEach { s ->
                j.beginObject()
                    .name("title").value(s.title.take(MAX_TEXT))
                    .name("tone").value(s.tone)
                    .name("empty").value(s.empty.take(MAX_TEXT))
                    .name("lines").beginArray()
                s.lines.take(MAX_LINES).forEach { l ->
                    j.beginObject()
                        .name("text").value(l.text.take(MAX_TEXT))
                        .name("detail").value(l.detail.take(MAX_TEXT))
                        .name("tone").value(l.tone)
                        .endObject()
                }
                j.endArray().endObject()
            }
            j.endArray().endObject()
        }

        j.name("stations").beginArray()
        stations.take(MAX_STATIONS).forEach { s ->
            j.beginObject()
                .name("call").value(s.call.take(MAX_CALL))
                .name("grid").value(s.grid.take(MAX_CALL))
                .name("lat").value(s.lat)
                .name("lon").value(s.lon)
                .name("lastHeardMs").value(s.lastHeardMs)
                .name("snr").value(s.snr)
                .name("approx").value(s.approx)
                .name("worked").value(s.worked)
                .name("bands").beginArray()
            s.bands.take(MAX_BANDS).forEach { j.value(it.take(MAX_CALL)) }
            j.endArray().endObject()
        }
        j.endArray()

        j.name("links").beginArray()
        links.take(MAX_LINKS).forEach { l ->
            j.beginObject()
                .name("a").value(l.a.take(MAX_CALL))
                .name("b").value(l.b.take(MAX_CALL))
                .name("snr").value(l.snr)
                .name("confirmed").value(l.confirmed)
                .name("lastHeardMs").value(l.lastHeardMs)
                .endObject()
        }
        j.endArray()
        return j.endObject().toString()
    }

    companion object {
        const val MAX_TRAFFIC = 500
        const val MAX_TEXT = 2000
        const val MAX_CALL = 32
        const val MAX_SECTIONS = 20
        const val MAX_LINES = 100
        const val MAX_STATIONS = 500
        const val MAX_LINKS = 1000
        const val MAX_BANDS = 12
    }
}
