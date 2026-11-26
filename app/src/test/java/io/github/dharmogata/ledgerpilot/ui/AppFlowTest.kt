package io.github.dharmogata.ledgerpilot.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.dharmogata.ledgerpilot.MainActivity
import io.github.dharmogata.ledgerpilot.TestApp
import io.github.dharmogata.ledgerpilot.domain.Category
import io.github.dharmogata.ledgerpilot.domain.OutboxState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** End-to-end on the JVM: the real activity, navigation, view models and database, with the fake server. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class AppFlowTest {
    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private val container get() = (rule.activity.application as TestApp).container

    private fun waitFor(text: String) = rule.waitUntilAtLeastOneExists(hasText(text, substring = true), 10_000)

    /** Lazy lists only compose what is on screen, so scroll the feed to an insight before looking for it. */
    private fun inFeed(text: String) = scrollFeedTo(hasText(text, substring = true))

    private fun scrollFeedTo(matcher: androidx.compose.ui.test.SemanticsMatcher) {
        // Policies and payments land in separate writes, so keep trying while the feed fills in.
        rule.waitUntil(10_000) { runCatching { rule.onNodeWithTag("agent-feed").performScrollToNode(matcher) }.isSuccess }
    }

    private fun clickInFeed(tag: String) {
        scrollFeedTo(hasTestTag(tag))
        rule.onNodeWithTag(tag).performClick()
    }

    @Test
    fun `the agent explains a renewal and queues it only after the amount is confirmed`() {
        inFeed("Car insurance ends in 12 days")
        rule.onNodeWithText("It does not renew by itself", substring = true).assertExists()

        clickInFeed("action-renewal-due:P-CAR:2026-12-08")
        waitFor("Renew Car insurance?")
        rule.onNodeWithText("Not now").performClick()
        assertEquals(0, runBlocking { container.renewals.pending.first().size })

        clickInFeed("action-renewal-due:P-CAR:2026-12-08")
        rule.onNodeWithText("Pay ₩712,000").performClick()
        inFeed("Car insurance renewal is on its way")
        assertEquals(OutboxState.QUEUED, runBlocking { container.renewals.pending.first().single().state })
    }

    @Test
    fun `a claim can be started from a policy and is filed with a reference`() {
        rule.waitUntilAtLeastOneExists(hasTestTag("agent-feed"), 10_000)
        rule.onNodeWithText("Policies").performClick()
        waitFor("Hanbit Fire & Marine")
        rule.onNodeWithText("Car insurance").performClick()
        waitFor("Start a claim")
        rule.onNodeWithText("Start a claim").performClick()
        waitFor("Step 1 of 3")

        rule.onNodeWithTag("claim-next").performClick()
        waitFor("Choose what happened.")
        rule.onNodeWithText("Accident or damage").performClick()
        rule.onNodeWithTag("claim-date").performClick()
        rule.onNodeWithText("OK").performClick() // today
        rule.onNodeWithTag("claim-next").performClick()

        waitFor("Step 2 of 3")
        rule.onNodeWithTag("claim-description").performTextInput("Rear-ended at a red light near Gangnam station")
        rule.onNodeWithTag("claim-amount").performTextInput("850000")
        rule.onNodeWithText("850,000").assertExists()
        rule.onNodeWithTag("claim-next").performClick()

        waitFor("Claiming ₩850,000")
        rule.onNodeWithTag("claim-submit").performClick()
        waitFor("Claim sent")
        rule.onNodeWithTag("claim-reference").assertExists()
        rule.onNodeWithText("Reference CLM-261126-0001").assertExists()
    }

    @Test
    fun `a payment no rule was sure about can be sorted from the agent's follow-up`() {
        inFeed("Sort them")
        rule.onNodeWithText("Sort them").performClick()
        rule.waitUntilAtLeastOneExists(hasTestTag("activity-list"), 10_000)
        rule.onNodeWithTag("activity-list").performScrollToNode(hasText("MO JIN TRADING"))
        rule.onNodeWithText("MO JIN TRADING").performClick()
        waitFor("What is MO JIN TRADING?")
        // Under Robolectric the sheet's open animation does not move it on screen, so a touch lands
        // outside it; invoke the chip's click action directly. On a device the touch works.
        rule.onNodeWithTag("category-SHOPPING").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitUntil(10_000) {
            runBlocking { container.ledger.transactions.first() }.first { it.merchant == "MO JIN TRADING" }.category == Category.SHOPPING
        }
        waitFor("MO JIN TRADING is Shopping from now on.")
    }
}
