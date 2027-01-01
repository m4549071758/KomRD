package dev.komrd.core.network.tls

import okhttp3.internal.tls.OkHostnameVerifier
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSession

/**
 * ピン留めした証明書そのものならホスト名の不一致を許す。
 * 自己署名証明書はSANを持たないことが多く、指紋で相手を特定できているため。
 */
internal class PinnedHostnameVerifier(
    private val serverId: String,
    private val trustStore: ServerTrustStore,
) : HostnameVerifier {
    override fun verify(
        hostname: String,
        session: SSLSession,
    ): Boolean = OkHostnameVerifier.verify(hostname, session) || isPinned(session)

    private fun isPinned(session: SSLSession): Boolean {
        val leaf =
            try {
                session.peerCertificates.firstOrNull() as? X509Certificate
            } catch (_: SSLPeerUnverifiedException) {
                null
            } ?: return false
        val fingerprint = leaf.sha256Fingerprint().normalizedFingerprint()
        return trustStore.pinnedCertificateFingerprints(serverId).any { it.normalizedFingerprint() == fingerprint }
    }
}
