package eu.kanade.tachiyomi.animeextension.all.universalsource

import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.network.GET
import keiyoushi.annotation.Source
import keiyoushi.utils.AnimeHttpLegacySource
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.Response
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.Jsoup
import java.net.URLEncoder

/**
 * Heuristic anime-site adapter. It intentionally uses shared structural signals
 * rather than site-specific selectors. Websites with unusual markup may not parse.
 */
@Source
abstract class UniversalAnimeSource : AnimeHttpLegacySource() {
    override val supportsLatest = true

    override fun popularAnimeRequest(page: Int): Request =
        GET(if (page <= 1) baseUrl else "$baseUrl/page/$page/", headers)

    override fun popularAnimeParse(response: Response): AnimesPage = parseCatalog(response)

    override fun latestUpdatesRequest(page: Int): Request =
        GET(if (page <= 1) baseUrl else "$baseUrl/page/$page/", headers)

    override fun latestUpdatesParse(response: Response): AnimesPage = parseCatalog(response)

    override fun searchAnimeRequest(page: Int, query: String, filters: AnimeFilterList): Request {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val discovered = discoverSearchRequest(encoded, page)
        return discovered ?: GET("$baseUrl/?s=$encoded", headers)
    }

    override fun searchAnimeParse(response: Response): AnimesPage = parseCatalog(response)

    override fun animeDetailsRequest(anime: SAnime): Request = GET(resolveUrl(anime.url), headers)

    override fun episodeListRequest(anime: SAnime): Request = GET(resolveUrl(anime.url), headers)

    override fun animeDetailsParse(response: Response): SAnime {
        val doc = response.asDocument()
        val anime = SAnime.create()
        val title = firstText(doc, "h1", "meta[property=og:title]", "meta[name=twitter:title]")
        anime.title = title.ifBlank { doc.title() }
        anime.thumbnail_url = firstAttr(doc, "meta[property=og:image]", "meta[name=twitter:image]", "img")
        anime.description = firstText(doc, ".description", ".summary", ".synopsis", "[itemprop=description]", "meta[name=description]")
        anime.genre = doc.select("a[href*=genre], a[href*=category], .genres a, .genre a")
            .map { it.text() }.filter { it.isNotBlank() }.distinct().joinToString(", ")
        anime.status = SAnime.UNKNOWN
        return anime
    }

    override fun episodeListParse(response: Response): List<SEpisode> {
        val doc = response.asDocument()
        val candidates = doc.select(
            "a[href*=episode], a[href*=watch], a[href*=play], .episodes a, .episode-list a, .episodelist a, .eplist a, [class*=episode] a",
        )
        val links = candidates.ifEmpty {
            doc.select("a[href]").filter { a ->
                val text = a.text().lowercase()
                Regex("(episode|ep\\.?|season|watch|\\b[0-9]{1,4}\\b)").containsMatchIn(text)
            }
        }
        return links.distinctBy { it.absUrl("href") }.mapNotNull { link ->
            val href = link.absUrl("href")
            val title = link.text().ifBlank { link.attr("title") }.trim()
            if (href.isBlank() || title.isBlank() || !href.startsWith("http")) return@mapNotNull null
            SEpisode.create().apply {
                name = title
                url = sourcePath(href)
                episode_number = Regex("(?:episode|ep\\.?|e)[\\s._-]*(\\d+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE)
                    .find(title)?.groupValues?.getOrNull(1)?.toFloatOrNull() ?: -1f
            }
        }.distinctBy { it.url }
    }

    override fun videoListRequest(episode: SEpisode): Request = GET(resolveUrl(episode.url), headers)

    override fun videoListParse(response: Response): List<Video> {
        val doc = response.asDocument()
        val found = linkedMapOf<String, Video>()
        doc.select("video[src], video source[src], source[src], a[href$=.m3u8], a[href$=.mp4], iframe[src]").forEach { el ->
            val raw = when (el.tagName()) {
                "iframe" -> el.absUrl("src")
                "a" -> el.absUrl("href")
                else -> el.absUrl("src")
            }
            if (raw.isBlank()) return@forEach
            val type = when {
                raw.contains(".m3u8", true) -> "HLS"
                raw.contains(".mp4", true) -> "MP4"
                el.tagName() == "iframe" -> "Embed"
                else -> "Video"
            }
            found.putIfAbsent(raw, Video(raw, type, raw, headers.toMultimap().mapValues { it.value.joinToString(",") }))
        }
        return found.values.toList()
    }

    private fun parseCatalog(response: Response): AnimesPage {
        val doc = response.asDocument()
        val cards = doc.select(
            "article, .anime, .item, .post, .film, .movie, .result, [class*=anime], [class*=item], [class*=movie], [class*=film], [class*=poster]",
        )
        val candidates = if (cards.isNotEmpty()) cards else doc.select("a[href]")
        val entries = candidates.mapNotNull { card ->
            val link = if (card.tagName() == "a") card else card.selectFirst("a[href]") ?: return@mapNotNull null
            val href = link.absUrl("href").ifBlank { card.selectFirst("a[href]")?.absUrl("href").orEmpty() }
            if (href.isBlank() || href == baseUrl || !href.startsWith("http")) return@mapNotNull null
            val image = card.selectFirst("img") ?: link.selectFirst("img")
            val title = firstText(card, "[title]", ".title", ".name", "h2", "h3", "h4").ifBlank {
                image?.attr("alt")?.takeIf { it.isNotBlank() } ?: link.text()
            }.trim()
            if (title.isBlank() || title.length > 180) return@mapNotNull null
            val thumb = image?.let { it.absUrl("data-src").ifBlank { it.absUrl("data-lazy-src") }.ifBlank { it.absUrl("src") } }.orEmpty()
            SAnime.create().apply {
                this.url = sourcePath(href)
                this.title = title
                this.thumbnail_url = thumb
            }
        }.distinctBy { it.url }
        val hasNext = doc.selectFirst("a[rel=next], .pagination a.next, a.next, .nav-links a") != null
        return AnimesPage(entries, hasNext)
    }

    /** Finds common search forms (GET or POST) from the site's homepage. */
    private fun discoverSearchRequest(encodedQuery: String, page: Int): Request? = try {
        client.newCall(GET(baseUrl, headers)).execute().use { response ->
            if (!response.isSuccessful) return@use null
            val doc = Jsoup.parse(response.body?.string().orEmpty(), baseUrl)
            val form = doc.select("form").firstOrNull { f ->
                f.select("input").any { input ->
                    val key = (" name=" + input.attr("name") + " " + input.attr("type") + " " + input.attr("placeholder")).lowercase()
                    key.contains("search") || key.contains("query") || key.contains("keyword") || key.contains(" name=q ") || key.contains(" name=s ")
                }
            } ?: return@use null
            val action = form.absUrl("action").ifBlank { baseUrl }
            val input = form.select("input").firstOrNull { el ->
                val key = (" name=" + el.attr("name") + " " + el.attr("type") + " " + el.attr("placeholder")).lowercase()
                key.contains("search") || key.contains("query") || key.contains("keyword") || el.attr("name") in setOf("s", "q")
            } ?: return@use null
            val key = input.attr("name").ifBlank { "s" }
            val method = form.attr("method").lowercase()
            if (method == "post") {
                val body = FormBody.Builder().add(key, java.net.URLDecoder.decode(encodedQuery, "UTF-8"))
                form.select("input[type=hidden][name]").forEach { body.add(it.attr("name"), it.attr("value")) }
                Request.Builder().url(action).headers(headers).post(body.build()).build()
            } else {
                val urlBuilder = action.toHttpUrlOrNull()?.newBuilder()
                    ?.addQueryParameter(key, java.net.URLDecoder.decode(encodedQuery, "UTF-8")) ?: return@use null
                if (page > 1) urlBuilder.addQueryParameter("page", page.toString())
                Request.Builder().url(urlBuilder.build()).headers(headers).get().build()
            }
        }
    } catch (_: Exception) {
        null
    }

    private fun sourcePath(url: String): String =
        if (url.startsWith("$baseUrl/")) url.removePrefix(baseUrl) else url

    private fun resolveUrl(url: String): String =
        if (url.startsWith("http://") || url.startsWith("https://")) url else baseUrl + "/" + url.removePrefix("/")

    private fun Response.asDocument(): Document = Jsoup.parse(body?.string().orEmpty(), request.url.toString())

    private fun firstText(doc: Element, vararg selectors: String): String = selectors.firstNotNullOfOrNull { selector ->
        doc.selectFirst(selector)?.let { el ->
            when {
                el.hasAttr("content") -> el.attr("content")
                el.hasAttr("title") -> el.attr("title")
                else -> el.text()
            }.takeIf { it.isNotBlank() }
        }
    }.orEmpty()

    private fun firstAttr(doc: Element, vararg selectors: String): String = selectors.firstNotNullOfOrNull { selector ->
        doc.selectFirst(selector)?.let { el ->
            (el.attr("content").ifBlank { el.attr("data-src") }.ifBlank { el.attr("src") })
                .takeIf { it.isNotBlank() }
        }
    }.orEmpty()
}
