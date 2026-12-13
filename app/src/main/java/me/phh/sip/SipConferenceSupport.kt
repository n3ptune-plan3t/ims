// SPDX-License-Identifier: GPL-2.0
package me.phh.sip

import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.xml.sax.InputSource

data class ConferenceParticipant(
    val entity: String,
    val displayText: String?,
    val endpoint: String?,
    val status: String,
)

data class ConferenceInfoUpdate(
    val state: String,
    val participants: List<ConferenceParticipant>,
)

internal object SipConferenceSupport {
    private val TAG_REGEX = Regex(";\\s*tag=([^;\\s>]+)", RegexOption.IGNORE_CASE)
    private val SIPFRAG_STATUS_REGEX = Regex("^SIP/2\\.0\\s+(\\d{3})\\b", RegexOption.MULTILINE)

    fun defaultConferenceFactoryUri(realm: String, overrideUri: String? = null): String {
        val trimmedOverride = overrideUri?.trim()
        if (!trimmedOverride.isNullOrEmpty()) return trimmedOverride
        val cleanRealm = realm.trim().ifEmpty { "ims.mnc001.mcc001.3gppnetwork.org" }
        return "sip:mmtel@conf-factory.$cleanRealm"
    }

    fun extractUriFromHeader(rawHeader: String): String {
        val trimmed = rawHeader.trim()
        val lt = trimmed.indexOf('<')
        val gt = trimmed.indexOf('>')
        if (lt >= 0 && gt > lt) {
            return trimmed.substring(lt + 1, gt).trim()
        }
        return trimmed.replace(TAG_REGEX, "").trim()
    }

    fun extractTagFromHeader(rawHeader: String): String? =
        TAG_REGEX.find(rawHeader)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }

    /**
     * Converts a `tel:` URI (e.g. `tel:+919876543210;phone-context=...`) into a `sip:` URI
     * so SIP URI parameters (`;method=INVITE`) and headers (`?Replaces=...`) are RFC-valid.
     * RFC 3966 forbids SIP header queries (`?Replaces=`) on `tel:` URIs.
     */
    fun toSipUriForRefer(rawTargetUri: String, realm: String): String {
        val clean = rawTargetUri.trim().substringBefore('?')
        val cleanRealm = realm.trim().ifEmpty { "ims.mnc001.mcc001.3gppnetwork.org" }
        if (clean.startsWith("tel:", ignoreCase = true)) {
            val number = clean.substring(4).substringBefore(';').trim()
            return "sip:$number@$cleanRealm;user=phone"
        }
        if (clean.startsWith("sip:", ignoreCase = true) || clean.startsWith("sips:", ignoreCase = true)) {
            return clean
        }
        return "sip:$clean@$cleanRealm;user=phone"
    }

    fun buildReplacesValue(
        callId: String,
        outgoing: Boolean,
        fromHeader: String,
        toHeader: String,
    ): String? {
        val cleanCallId = callId.trim()
        if (cleanCallId.isEmpty()) return null
        val localHeader = if (outgoing) fromHeader else toHeader
        val remoteHeader = if (outgoing) toHeader else fromHeader
        val fromTag = extractTagFromHeader(localHeader) ?: return null
        val toTag = extractTagFromHeader(remoteHeader) ?: return null
        return "$cleanCallId;to-tag=$toTag;from-tag=$fromTag"
    }

    fun encodeReplacesForReferTo(replaces: String): String {
        val sb = StringBuilder(replaces.length + 16)
        for (ch in replaces) {
            when (ch) {
                '@' -> sb.append("%40")
                ';' -> sb.append("%3B")
                '=' -> sb.append("%3D")
                ',' -> sb.append("%2C")
                ' ' -> sb.append("%20")
                '+' -> sb.append("%2B")
                '?' -> sb.append("%3F")
                '&' -> sb.append("%26")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun buildReferToInviteWithReplaces(
        targetUri: String,
        replacesValue: String,
        realm: String = "ims.mnc001.mcc001.3gppnetwork.org",
    ): String {
        val sipTarget = toSipUriForRefer(targetUri, realm)
        val encodedReplaces = encodeReplacesForReferTo(replacesValue)
        return "<$sipTarget;method=INVITE?Replaces=$encodedReplaces>"
    }

    fun buildReferToInvite(targetUri: String): String {
        val cleanTarget = targetUri.trim().substringBefore('?')
        return "<$cleanTarget>"
    }

    fun buildReferToBye(
        targetUri: String,
        realm: String = "ims.mnc001.mcc001.3gppnetwork.org",
    ): String {
        val sipTarget = toSipUriForRefer(targetUri, realm)
        return "<$sipTarget;method=BYE>"
    }

    fun normalizeParticipantTargetUri(rawParticipant: String, realm: String): String {
        val trimmed = rawParticipant.trim()
        if (trimmed.startsWith("sip:", ignoreCase = true) ||
            trimmed.startsWith("tel:", ignoreCase = true)
        ) {
            return trimmed
        }
        return if (trimmed.startsWith("+")) {
            "tel:$trimmed"
        } else {
            "sip:$trimmed@$realm;user=phone"
        }
    }

    fun parseSipFragStatusCode(sipFrag: String): Int? =
        SIPFRAG_STATUS_REGEX.find(sipFrag.trim())?.groupValues?.getOrNull(1)?.toIntOrNull()

    fun parseConferenceInfoDocument(xml: String): ConferenceInfoUpdate {
        val trimmed = xml.trim()
        if (trimmed.isEmpty()) return ConferenceInfoUpdate("full", emptyList())
        return try {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
                setFeature("http://xml.org/sax/features/external-general-entities", false)
                setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            }
            val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(trimmed)))
            val rootState = doc.documentElement?.getAttribute("state")?.trim()?.lowercase()
                ?.takeIf { it.isNotEmpty() } ?: "full"
            val userNodes = doc.getElementsByTagNameNS("*", "user").let { nsList ->
                if (nsList.length > 0) nsList else doc.getElementsByTagName("user")
            }
            val result = ArrayList<ConferenceParticipant>(userNodes.length)
            for (i in 0 until userNodes.length) {
                val userEl = userNodes.item(i) as? Element ?: continue
                val entity = userEl.getAttribute("entity").trim()
                if (entity.isEmpty()) continue
                val userState = userEl.getAttribute("state").trim().lowercase()
                val displayText = firstChildText(userEl, "display-text")
                val endpointEl = firstChildElement(userEl, "endpoint")
                val endpoint = endpointEl?.getAttribute("entity")?.trim()?.takeIf { it.isNotEmpty() }
                val rawStatus = if (userState == "deleted") {
                    "disconnected"
                } else {
                    endpointEl?.let { firstChildText(it, "status") }
                        ?: firstChildText(userEl, "status")
                        ?: "connected"
                }
                result.add(
                    ConferenceParticipant(
                        entity = entity,
                        displayText = displayText,
                        endpoint = endpoint ?: entity,
                        status = normalizeConferenceStatus(rawStatus),
                    ),
                )
            }
            ConferenceInfoUpdate(state = rootState, participants = result)
        } catch (_: Throwable) {
            ConferenceInfoUpdate("full", emptyList())
        }
    }

    fun parseConferenceInfoXml(xml: String): List<ConferenceParticipant> =
        parseConferenceInfoDocument(xml).participants

    fun mergeConferenceParticipants(
        existing: List<ConferenceParticipant>,
        update: ConferenceInfoUpdate,
    ): List<ConferenceParticipant> {
        if (update.state == "full") {
            return update.participants
        }
        val merged = LinkedHashMap<String, ConferenceParticipant>(existing.size + update.participants.size)
        for (p in existing) {
            merged[p.entity] = p
        }
        for (p in update.participants) {
            merged[p.entity] = p
        }
        return merged.values.toList()
    }

    fun normalizeConferenceStatus(rawStatus: String): String =
        when (rawStatus.trim().lowercase()) {
            "connected", "on-hold", "dialing-out", "dialing-in", "alerting",
            "pending", "disconnecting", "disconnected", "muted-via-focus",
            "connect-fail", "sendonly", "sendrecv" -> rawStatus.trim().lowercase()
            else -> "connected"
        }

    private fun firstChildElement(parent: Element, localName: String): Element? {
        val ns = parent.getElementsByTagNameNS("*", localName)
        if (ns.length > 0) return ns.item(0) as? Element
        val plain = parent.getElementsByTagName(localName)
        if (plain.length > 0) return plain.item(0) as? Element
        return null
    }

    private fun firstChildText(parent: Element, localName: String): String? =
        firstChildElement(parent, localName)?.textContent?.trim()?.takeIf { it.isNotEmpty() }
}
