package me.phh.sip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SipConferenceSupportTest {
    @Test
    fun buildsReplacesForOutgoingAndIncomingDialogs() {
        val outgoingReplaces = SipConferenceSupport.buildReplacesValue(
            callId = "call-1@10.0.0.1",
            outgoing = true,
            fromHeader = "<sip:+911111111111@ims.mnc855.mcc405.3gppnetwork.org>;tag=localTag1",
            toHeader = "<tel:+912222222222>;tag=remoteTag1",
        )
        assertEquals("call-1@10.0.0.1;to-tag=remoteTag1;from-tag=localTag1", outgoingReplaces)

        val incomingReplaces = SipConferenceSupport.buildReplacesValue(
            callId = "call-2@10.0.0.2",
            outgoing = false,
            fromHeader = "<tel:+913333333333>;tag=remoteTag2",
            toHeader = "<sip:+911111111111@ims.mnc855.mcc405.3gppnetwork.org>;tag=localTag2",
        )
        assertEquals("call-2@10.0.0.2;to-tag=remoteTag2;from-tag=localTag2", incomingReplaces)
    }

    @Test
    fun encodesReferToInviteWithReplacesForSipAndTelUris() {
        val realm = "ims.mnc855.mcc405.3gppnetwork.org"
        val sipReferTo = SipConferenceSupport.buildReferToInviteWithReplaces(
            targetUri = "sip:+919876543210@$realm;user=phone",
            replacesValue = "abc@10.1.2.3;to-tag=r1;from-tag=l1",
            realm = realm,
        )
        assertEquals(
            "<sip:+919876543210@$realm;user=phone;method=INVITE?Replaces=abc%4010.1.2.3%3Bto-tag%3Dr1%3Bfrom-tag%3Dl1>",
            sipReferTo,
        )

        // Jio uses tel: URIs in To/From; RFC 3966 forbids ?Replaces= on tel:, so it must convert to sip:...;user=phone.
        val telReferTo = SipConferenceSupport.buildReferToInviteWithReplaces(
            targetUri = "tel:+919876543210;phone-context=ims.mnc855.mcc405.3gppnetwork.org",
            replacesValue = "abc@10.1.2.3;to-tag=r1;from-tag=l1",
            realm = realm,
        )
        assertEquals(
            "<sip:+919876543210@$realm;user=phone;method=INVITE?Replaces=abc%4010.1.2.3%3Bto-tag%3Dr1%3Bfrom-tag%3Dl1>",
            telReferTo,
        )

        val telBye = SipConferenceSupport.buildReferToBye("tel:+919876543210", realm)
        assertEquals("<sip:+919876543210@$realm;user=phone;method=BYE>", telBye)
    }

    @Test
    fun parsesConferenceInfoXmlFullAndPartialUpdates() {
        val fullXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <conference-info xmlns="urn:ietf:params:xml:ns:conference-info"
                             entity="sip:conf123@ims.mnc855.mcc405.3gppnetwork.org"
                             state="full" version="1">
              <users>
                <user entity="tel:+919876543210">
                  <display-text>Alice</display-text>
                  <endpoint entity="tel:+919876543210">
                    <status>connected</status>
                  </endpoint>
                </user>
                <user entity="tel:+919123456789">
                  <endpoint entity="tel:+919123456789">
                    <status>on-hold</status>
                  </endpoint>
                </user>
              </users>
            </conference-info>
        """.trimIndent()

        val fullDoc = SipConferenceSupport.parseConferenceInfoDocument(fullXml)
        assertEquals("full", fullDoc.state)
        assertEquals(2, fullDoc.participants.size)
        assertEquals("tel:+919876543210", fullDoc.participants[0].entity)
        assertEquals("Alice", fullDoc.participants[0].displayText)
        assertEquals("connected", fullDoc.participants[0].status)
        assertEquals("on-hold", fullDoc.participants[1].status)

        val partialXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <conference-info xmlns="urn:ietf:params:xml:ns:conference-info"
                             entity="sip:conf123@ims.mnc855.mcc405.3gppnetwork.org"
                             state="partial" version="2">
              <users>
                <user entity="tel:+919123456789" state="deleted">
                  <endpoint entity="tel:+919123456789">
                    <status>disconnected</status>
                  </endpoint>
                </user>
              </users>
            </conference-info>
        """.trimIndent()

        val partialDoc = SipConferenceSupport.parseConferenceInfoDocument(partialXml)
        val merged = SipConferenceSupport.mergeConferenceParticipants(fullDoc.participants, partialDoc)
        assertEquals(2, merged.size)
        assertEquals("connected", merged[0].status)
        assertEquals("disconnected", merged[1].status)
    }

    @Test
    fun parsesSipFragAndDefaultConferenceFactoryUri() {
        assertEquals(200, SipConferenceSupport.parseSipFragStatusCode("SIP/2.0 200 OK\r\n"))
        assertEquals(180, SipConferenceSupport.parseSipFragStatusCode("SIP/2.0 180 Ringing"))
        assertNull(SipConferenceSupport.parseSipFragStatusCode("not a sipfrag"))
        assertEquals(
            "sip:mmtel@conf-factory.ims.mnc855.mcc405.3gppnetwork.org",
            SipConferenceSupport.defaultConferenceFactoryUri("ims.mnc855.mcc405.3gppnetwork.org"),
        )
    }
}
