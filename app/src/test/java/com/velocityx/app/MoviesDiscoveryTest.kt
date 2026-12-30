package com.velocityx.app

import com.velocityx.app.core.movies.ArchiveOrgClient
import com.velocityx.app.core.movies.MovieLanguage
import com.velocityx.app.core.movies.MovieSource
import com.velocityx.app.core.movies.TmdbClient
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MoviesDiscoveryTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun archiveSearchParsesMultiLanguageMoviesAndStripsHtml() = runTest {
        val body = """
            {
              "response": {
                "docs": [
                  {
                    "identifier": "classic_malayalam_film",
                    "title": "Classic Malayalam Film",
                    "description": ["<p>A restored <b>classic</b> drama.</p>"],
                    "year": "1968",
                    "language": "Malayalam"
                  },
                  {
                    "identifier": "missing_title_doc",
                    "description": "Should be skipped"
                  }
                ]
              }
            }
        """.trimIndent()
        server.enqueue(MockResponse().setBody(body).setResponseCode(200))

        val client = ArchiveOrgClient(baseUrl = server.url("/").toString().trimEnd('/'))
        val result = client.searchMovies(query = "classic", language = MovieLanguage.MALAYALAM)
        assertTrue(result.isSuccess)
        val movies = result.getOrThrow()
        assertEquals(1, movies.size)
        val m = movies.first()
        assertEquals(MovieSource.ARCHIVE_ORG, m.source)
        assertEquals("ia_classic_malayalam_film", m.id)
        assertEquals("ml", m.languageCode)
        assertEquals("Malayalam", m.languageLabel)
        assertEquals("A restored classic drama.", m.overview)
    }

    @Test
    fun archiveMetadataPrefersFullMp4Over512kbPreview() = runTest {
        val body = """
            {
              "files": [
                { "name": "movie_512kb.mp4", "format": "512Kb MPEG4", "size": "45000000" },
                { "name": "movie_full.mp4", "format": "MPEG4", "size": "650000000" },
                { "name": "thumb.jpg", "format": "JPEG", "size": "12000" }
              ]
            }
        """.trimIndent()
        server.enqueue(MockResponse().setBody(body).setResponseCode(200))

        val client = ArchiveOrgClient(baseUrl = server.url("/").toString().trimEnd('/'))
        val res = client.resolveBestMp4("classic_film")
        assertTrue(res.isSuccess)
        val file = res.getOrThrow()
        assertNotNull(file)
        assertEquals("movie_full.mp4", file!!.fileName)
        assertEquals(650_000_000L, file.sizeBytes)
        assertTrue(file.downloadUrl.endsWith("/download/classic_film/movie_full.mp4"))
    }

    @Test
    fun tmdbDiscoverNewOnOttSendsIndiaRegionAndLanguage() = runTest {
        val body = """
            {
              "results": [
                {
                  "id": 98765,
                  "title": "Sample Malayalam Release",
                  "overview": "A fresh release on OTT.",
                  "original_language": "ml",
                  "release_date": "2026-12-01",
                  "vote_average": 8.4,
                  "poster_path": "/sample.jpg"
                }
              ]
            }
        """.trimIndent()
        server.enqueue(MockResponse().setBody(body).setResponseCode(200))

        val client = TmdbClient(baseUrl = server.url("/3").toString())
        val result = client.discoverNewOnOtt(
            apiKey = "test_key",
            language = MovieLanguage.MALAYALAM,
            region = "IN",
            todayIso = "2026-12-30"
        )
        assertTrue(result.isSuccess)
        val movies = result.getOrThrow()
        assertEquals(1, movies.size)
        assertEquals("tmdb_98765", movies.first().id)
        assertEquals("Malayalam", movies.first().languageLabel)
        assertEquals(8.4, movies.first().rating, 0.01)

        val recorded = server.takeRequest()
        val path = recorded.path.orEmpty()
        assertTrue(path.contains("watch_region=IN"))
        assertTrue(path.contains("with_original_language=ml"))
        assertTrue(path.contains("flatrate"))
    }

    @Test
    fun tmdbWatchProvidersParsesAndDeduplicatesIndiaProviders() = runTest {
        val body = """
            {
              "results": {
                "IN": {
                  "link": "https://www.themoviedb.org/movie/98765/watch?locale=IN",
                  "flatrate": [
                    { "provider_id": 8, "provider_name": "Netflix", "logo_path": "/n.png" },
                    { "provider_id": 119, "provider_name": "Amazon Prime Video", "logo_path": "/p.png" }
                  ],
                  "rent": [
                    { "provider_id": 8, "provider_name": "Netflix", "logo_path": "/n.png" },
                    { "provider_id": 2, "provider_name": "Apple TV", "logo_path": "/a.png" }
                  ]
                }
              }
            }
        """.trimIndent()
        server.enqueue(MockResponse().setBody(body).setResponseCode(200))

        val client = TmdbClient(baseUrl = server.url("/3").toString())
        val result = client.fetchOttProviders(apiKey = "test_key", tmdbMovieId = 98765, region = "IN")
        assertTrue(result.isSuccess)
        val (link, providers) = result.getOrThrow()
        assertEquals("https://www.themoviedb.org/movie/98765/watch?locale=IN", link)
        assertEquals(3, providers.size)
        assertEquals("Netflix", providers[0].name)
        assertEquals("Stream", providers[0].kind)
        assertEquals("Amazon Prime Video", providers[1].name)
        assertEquals("Apple TV", providers[2].name)
        assertEquals("Rent", providers[2].kind)
    }
}
