package btm.m.auraplayer.provider.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

class ProviderRegistry(providers: List<MusicProvider>) {
    private val ordered = providers.distinctBy { it.id }
    private val byId = ordered.associateBy { it.id }

    val all: List<MusicProvider> get() = ordered

    operator fun get(providerId: String): MusicProvider? = byId[providerId]

    fun requiring(providerId: String): MusicProvider =
        byId[providerId] ?: error("Unknown music provider: $providerId")

    suspend fun searchAll(
        request: ProviderSearchRequest,
        providerIds: Collection<String> = ordered.map(MusicProvider::id),
    ): List<ProviderSearchBatch> = coroutineScope {
        providerIds.distinct().mapNotNull(byId::get).map { provider ->
            async {
                try {
                    ProviderSearchBatch(
                        providerId = provider.id,
                        providerName = provider.displayName,
                        tracks = provider.search(request).take(request.limit.coerceAtLeast(1)),
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ProviderSearchBatch(
                        providerId = provider.id,
                        providerName = provider.displayName,
                        tracks = emptyList(),
                        error = e.message ?: e::class.java.simpleName,
                    )
                }
            }
        }.awaitAll()
    }
}
