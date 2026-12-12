// SPDX-License-Identifier: GPL-2.0
package me.phh.sip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SipConferenceSupportTest {
    @Test
    fun defaultConferenceFactoryUri_uses3gppFormat() {
        assertEquals(
            "sip:mmtel@conf-factory.ims.mnc874.mcc405.3gppnetwork.org",
            SipConferenceSupport.defaultConferenceFactoryUri("ims.mnc874.mcc405.3gppnetwork.org"),
        )
        assertEquals(
            "sip:conf@custom.example.com",
            SipConferenceSupport.defaultConferenceFactoryUri(
                "ims.mnc874.mcc405.3gppnetwork.org",
                "sip:conf@custom.example.com",
            ),
        )
    }

    @Test
    fun buildReplacesAndReferTo_outgoingAndIncoming() {
        val outgoingReplaces = SipConferenceSupport.buildReplacesValue(
            callId = "abc@10.0.0.1",
            outgoing = true,
            fromHeader = "<sip:+911111111111@ims.mnc874.mcc405.3gppnetwork.org>;tag=loc1",
            toHeader = "<tel:+912222222222>;tag=rem2",
        )
        assertEquals("abc@10.0.0.1;to-tag=rem2;from-tag=loc1", outgoingReplaces)

        val incomingReplaces = SipConferenceSupport.buildReplacesValue(
            callId = "def@10.0.0.2",
            outgoing = false,
            fromHeader = "\"Bob\" <sip:+913333333333@ims.mnc874.mcc405.3gppnetwork.org;user=phone>;tag=rem3",
            toHeader = "<sip:+911111111111@ims.mnc874.mcc405.3gppnetwork.org>;tag=loc4",
        )
        assertEquals("def@10.0.0.2;to-tag=rem3;from-tag=loc4", incomingReplaces)

        val referTo = SipConferenceSupport.buildReferToInviteWithReplaces(
            targetUri = SipConferenceSupport.extractUriFromHeader(
                "\"Bob\" <sip:+913333333333@ims.mnc874.mcc405.3gppnetwork.org;user=phone>;tag=rem3",
            ),
            replacesValue = incomingReplaces!!,
        )
        assertEquals(
            "<sip:+913333333333@ims.mnc874.mcc405.3gppnetwork.org;user=phone;method=INVITE?Replaces=def%4010.0.0.2%3Bto-tag%3Drem3%3Bfrom-tag%3Dloc4>",
            referTo,
        )
    }

    @Test
    fun parseConferenceInfoXml_parsesParticipantsAndStatuses() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <conference-info xmlns="urn:ietf:params:xml:ns:conference-info" entity="sip:conf123@ims.mnc874.mcc405.3gppnetwork.org" state="full" version="1">
              <users>
                <user entity="tel:+919876543210">
                  <display-text>Alice</display-text>
                  <endpoint entity="tel:+919876543210">
                    <status>connected</status>
                  </endpoint>
                </user>
                <user entity="sip:+911234567890@ims.mnc874.mcc405.3gppnetwork.org">
                  <endpoint entity="sip:+911234567890@ims.mnc874.mcc405.3gppnetwork.org">
                    <status>dialing-out</status>
                  </endpoint>
                </user>
              </users>
            </conference-info>
        """.trimIndent()

        val participants = SipConferenceSupport.parseConferenceInfoXml(xml)
        assertEquals(2, participants.size)
        assertEquals("tel:+919876543210", participants[0].entity)
        assertEquals("Alice", participants[0].displayText)
        assertEquals("connected", participants[0].status)
        assertEquals("sip:+911234567890@ims.mnc874.mcc405.3gppnetwork.org", participants[1].entity)
        assertNull(participants[1].displayText)
        assertEquals("dialing-out", participants[1].status)
    }

    @Test
    fun parseSipFragStatusCode_extractsStatus() {
        assertEquals(100, SipConferenceSupport.parseSipFragStatusCode("SIP/2.0 100 Trying\r\n"))
        assertEquals(200, SipConferenceSupport.parseSipFragStatusCode("SIP/2.0 200 OK\r\n"))
        assertNull(SipConferenceSupport.parseSipFragStatusCode("invalid"))
    }
}
