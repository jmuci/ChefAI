package com.tenmilelabs.chefai.recipes.data.repository

import com.google.common.truth.Truth.assertThat
import com.tenmilelabs.chefai.core.data.repository.FakeMetadataRepository
import com.tenmilelabs.chefai.core.testutil.testIngredients
import com.tenmilelabs.chefai.recipes.domain.model.RecipeImportResult
import com.tenmilelabs.recipescraper.RecipeHtmlParser
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Test

private const val JSON_LD_RECIPE_HTML = """
    <html><head>
    <script type="application/ld+json">
    {
      "@type": "Recipe",
      "name": "Mock Recipe",
      "recipeIngredient": ["2 cups flour", "1 cup sugar"],
      "recipeInstructions": ["Mix.", "Bake."]
    }
    </script>
    </head><body></body></html>
"""

// Too little text for the parser to tell the language on its own, so only a header can supply it.
private const val TERSE_RECIPE_HTML = """
    <html><head>
    <script type="application/ld+json">
    {"@type": "Recipe", "name": "Gazpacho", "recipeIngredient": ["1 kg tomates"]}
    </script>
    </head><body></body></html>
"""

private const val NO_RECIPE_HTML = "<html><body><h1>Just a blog post</h1></body></html>"

class DefaultRecipeImporterTest {

    private fun importer(
        engine: MockEngine,
        renderedHtmlFetcher: FakeRenderedHtmlFetcher = FakeRenderedHtmlFetcher(),
        hostResolver: FakeHostResolver = FakeHostResolver(),
    ): DefaultRecipeImporter = DefaultRecipeImporter(
        httpClient = HttpClient(engine) { expectSuccess = true; followRedirects = false },
        recipeHtmlParser = RecipeHtmlParser(),
        renderedHtmlFetcher = renderedHtmlFetcher,
        metadataRepository = FakeMetadataRepository(),
        hostResolver = hostResolver,
        ioDispatcher = Dispatchers.Unconfined,
    )

    private fun htmlEngine(html: String, contentType: String = "text/html") = MockEngine { _ ->
        respond(
            content = ByteReadChannel(html),
            status = HttpStatusCode.OK,
            headers = headersOf(HttpHeaders.ContentType, contentType),
        )
    }

    @Test
    fun `imports a JSON-LD recipe and maps ingredients against the known catalog`() = runTest {
        val result = importer(htmlEngine(JSON_LD_RECIPE_HTML)).import("https://example.com/recipe")

        val success = result as? RecipeImportResult.Success
        assertThat(success).isNotNull()
        assertThat(success!!.draft.title).isEqualTo("Mock Recipe")
        val flourIngredient = success.draft.ingredients.find { it.ingredientDisplayName.equals("flour", ignoreCase = true) }
        assertThat(flourIngredient).isNotNull()
        assertThat(flourIngredient!!.ingredientId).isEqualTo(testIngredients.first { it.displayName == "Flour" }.uuid)
    }

    @Test
    fun `passes the Content-Language header to the parser as a language signal`() = runTest {
        val engine = MockEngine { _ ->
            respond(
                content = ByteReadChannel(TERSE_RECIPE_HTML),
                status = HttpStatusCode.OK,
                headers = headersOf(
                    HttpHeaders.ContentType to listOf("text/html"),
                    HttpHeaders.ContentLanguage to listOf("es-ES"),
                ),
            )
        }

        val draft = (importer(engine).import("https://example.com/gazpacho") as? RecipeImportResult.Success)?.draft

        assertThat(draft?.languageCode).isEqualTo("es")
        // A header alone is page-level: kept as the guess, but the user is asked.
        assertThat(draft?.languageNeedsConfirmation).isTrue()
    }

    @Test
    fun `leaves the language unknown when no signal names one`() = runTest {
        val draft = (importer(htmlEngine(TERSE_RECIPE_HTML)).import("https://example.com/gazpacho")
            as? RecipeImportResult.Success)?.draft

        assertThat(draft?.languageCode).isNull()
        assertThat(draft?.languageNeedsConfirmation).isTrue()
    }

    @Test
    fun `returns NoRecipeFound when the page has no recipe markup`() = runTest {
        val result = importer(htmlEngine(NO_RECIPE_HTML)).import("https://example.com/blog")

        assertThat(result).isEqualTo(RecipeImportResult.NoRecipeFound)
    }

    @Test
    fun `returns NetworkError on a 404`() = runTest {
        val engine = MockEngine { respondError(HttpStatusCode.NotFound) }

        val result = importer(engine).import("https://example.com/missing")

        assertThat(result).isInstanceOf(RecipeImportResult.NetworkError::class.java)
    }

    @Test
    fun `returns NetworkError when the content type is not html`() = runTest {
        val result = importer(htmlEngine(JSON_LD_RECIPE_HTML, contentType = "application/pdf"))
            .import("https://example.com/file.pdf")

        assertThat(result).isInstanceOf(RecipeImportResult.NetworkError::class.java)
    }

    @Test
    fun `returns InvalidUrl for text that isn't a url`() = runTest {
        val result = importer(htmlEngine(JSON_LD_RECIPE_HTML)).import("not a url")

        assertThat(result).isEqualTo(RecipeImportResult.InvalidUrl)
    }

    @Test
    fun `returns InvalidUrl for a localhost address`() = runTest {
        val result = importer(htmlEngine(JSON_LD_RECIPE_HTML)).import("http://localhost:8080/x")

        assertThat(result).isEqualTo(RecipeImportResult.InvalidUrl)
    }

    @Test
    fun `returns InvalidUrl for a private-network address`() = runTest {
        val hostResolver = FakeHostResolver(mapOf("192.168.1.5" to FakeHostResolver.literal("192.168.1.5")))

        val result = importer(htmlEngine(JSON_LD_RECIPE_HTML), hostResolver = hostResolver).import("http://192.168.1.5/x")

        assertThat(result).isEqualTo(RecipeImportResult.InvalidUrl)
    }

    @Test
    fun `returns InvalidUrl for a hostname whose DNS record points at a blocked address`() = runTest {
        val hostResolver = FakeHostResolver(mapOf("evil.example.com" to FakeHostResolver.literal("169.254.169.254")))

        val result = importer(htmlEngine(JSON_LD_RECIPE_HTML), hostResolver = hostResolver)
            .import("https://evil.example.com/recipe")

        assertThat(result).isEqualTo(RecipeImportResult.InvalidUrl)
    }

    @Test
    fun `returns NetworkError when the host does not resolve, as when offline`() = runTest {
        // Given DNS resolves nothing (airplane mode, or a site that doesn't exist)
        val hostResolver = FakeHostResolver(mapOf("www.bbcgoodfood.com" to emptyList()))

        // When a well-formed link is imported
        val result = importer(htmlEngine(JSON_LD_RECIPE_HTML), hostResolver = hostResolver)
            .import("https://www.bbcgoodfood.com/recipes/easy-pancakes")

        // Then it is a connection problem, not a bad link
        assertThat(result).isInstanceOf(RecipeImportResult.NetworkError::class.java)
    }

    @Test
    fun `returns InvalidUrl for a bare word that does not resolve`() = runTest {
        val hostResolver = FakeHostResolver(mapOf("pancakes" to emptyList()))

        val result = importer(htmlEngine(JSON_LD_RECIPE_HTML), hostResolver = hostResolver).import("pancakes")

        assertThat(result).isEqualTo(RecipeImportResult.InvalidUrl)
    }

    // --- Rendered fallback ---

    @Test
    fun `does not render when the http fetch already produced a recipe`() = runTest {
        val fetcher = FakeRenderedHtmlFetcher(JSON_LD_RECIPE_HTML)

        val result = importer(htmlEngine(JSON_LD_RECIPE_HTML), fetcher).import("https://example.com/recipe")

        assertThat(result).isInstanceOf(RecipeImportResult.Success::class.java)
        assertThat(fetcher.callCount).isEqualTo(0)
    }

    @Test
    fun `renders in a browser engine when the site refuses the http client`() = runTest {
        val engine = MockEngine { respondError(HttpStatusCode.Forbidden) }
        val fetcher = FakeRenderedHtmlFetcher(JSON_LD_RECIPE_HTML)

        val result = importer(engine, fetcher).import("https://blocked.example.com/recipe")

        val success = result as? RecipeImportResult.Success
        assertThat(success).isNotNull()
        assertThat(success!!.draft.title).isEqualTo("Mock Recipe")
        assertThat(fetcher.lastUrl).isEqualTo("https://blocked.example.com/recipe")
    }

    @Test
    fun `asks for a visible browser when rendering cannot get past the refusal either`() = runTest {
        val engine = MockEngine { respondError(HttpStatusCode.Forbidden) }
        // The bot check is still up, so the rendered DOM has no recipe on it.
        val fetcher = FakeRenderedHtmlFetcher(NO_RECIPE_HTML)

        val result = importer(engine, fetcher).import("https://blocked.example.com/recipe")

        assertThat(result).isEqualTo(RecipeImportResult.NeedsBrowser("https://blocked.example.com/recipe"))
    }

    @Test
    fun `renders when the page loaded but carried no recipe markup`() = runTest {
        // A JS-rendered site: the shell arrives empty and the markup only exists after scripts run.
        val fetcher = FakeRenderedHtmlFetcher(JSON_LD_RECIPE_HTML)

        val result = importer(htmlEngine(NO_RECIPE_HTML), fetcher).import("https://spa.example.com/recipe")

        assertThat(result).isInstanceOf(RecipeImportResult.Success::class.java)
    }

    @Test
    fun `stays NoRecipeFound rather than sending the user to a browser for a page with no recipe`() = runTest {
        val fetcher = FakeRenderedHtmlFetcher(NO_RECIPE_HTML)

        val result = importer(htmlEngine(NO_RECIPE_HTML), fetcher).import("https://example.com/blog")

        assertThat(result).isEqualTo(RecipeImportResult.NoRecipeFound)
    }

    @Test
    fun `does not render a 404 — a browser would not find the page either`() = runTest {
        val engine = MockEngine { respondError(HttpStatusCode.NotFound) }
        val fetcher = FakeRenderedHtmlFetcher(JSON_LD_RECIPE_HTML)

        val result = importer(engine, fetcher).import("https://example.com/missing")

        assertThat(result).isInstanceOf(RecipeImportResult.NetworkError::class.java)
        assertThat(fetcher.callCount).isEqualTo(0)
    }

    // --- Redirects ---

    @Test
    fun `follows a redirect to a safe address and imports from it`() = runTest {
        val engine = MockEngine { request ->
            if (request.url.toString() == "https://example.com/original") {
                respond(
                    content = ByteReadChannel(ByteArray(0)),
                    status = HttpStatusCode.MovedPermanently,
                    headers = headersOf(HttpHeaders.Location, "https://example.com/final"),
                )
            } else {
                respond(
                    content = ByteReadChannel(JSON_LD_RECIPE_HTML),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "text/html"),
                )
            }
        }

        val result = importer(engine).import("https://example.com/original")

        assertThat(result).isInstanceOf(RecipeImportResult.Success::class.java)
    }

    @Test
    fun `returns NetworkError rather than following a redirect to a blocked address`() = runTest {
        val hostResolver = FakeHostResolver(mapOf("internal.attacker.example" to FakeHostResolver.literal("169.254.169.254")))
        val engine = MockEngine {
            respond(
                content = ByteReadChannel(ByteArray(0)),
                status = HttpStatusCode.Found,
                headers = headersOf(HttpHeaders.Location, "https://internal.attacker.example/steal"),
            )
        }

        val result = importer(engine, hostResolver = hostResolver).import("https://example.com/original")

        assertThat(result).isInstanceOf(RecipeImportResult.NetworkError::class.java)
    }

    @Test
    fun `gives up after too many redirects rather than looping forever`() = runTest {
        var hops = 0
        val engine = MockEngine {
            hops++
            respond(
                content = ByteReadChannel(ByteArray(0)),
                status = HttpStatusCode.Found,
                headers = headersOf(HttpHeaders.Location, "https://example.com/hop-$hops"),
            )
        }

        val result = importer(engine).import("https://example.com/start")

        assertThat(result).isInstanceOf(RecipeImportResult.NetworkError::class.java)
        // The initial request plus MAX_REDIRECT_HOPS follow-ups, no more.
        assertThat(hops).isEqualTo(6)
    }
}
