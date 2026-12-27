# JARVIS Razorpay Test Mode

Use this before the merchant account is approved for Live Mode. Test Mode does not charge real money and is stored separately from Live Premium records.

## 1. Prepare Supabase test-only storage

1. Open the Supabase project already used by the JARVIS Render backend.
2. Open **SQL Editor**.
3. Run the entire file `backend/RAZORPAY_TEST_SCHEMA.sql` from this repository.
4. Confirm the tables `jarvis_test_payment_orders` and `jarvis_test_subscriptions` and function `jarvis_activate_test_payment` were created.

These are isolated from `jarvis_payment_orders`, `jarvis_subscriptions`, and `jarvis_activate_payment`. Do not remove or rename the Live tables.

## 2. Generate Razorpay Test Mode API keys

1. Open the Razorpay Dashboard.
2. Switch to **Test Mode**.
3. Open **Account & Settings → API Keys** and generate Test Mode keys.
4. Keep the Test Key ID and Test Key Secret private. The Key ID must begin with `rzp_test_`.

Never place the Key Secret in the APK, source code, GitHub, screenshots, or chat.

## 3. Configure the existing Render service for testing

Open Render → service **jarvis-ai-backend-us** → **Environment**. Add these variables:

| Variable | Value |
| --- | --- |
| `JARVIS_RAZORPAY_MODE` | `test` |
| `RAZORPAY_TEST_KEY_ID` | Test Mode Key ID (`rzp_test_...`) |
| `RAZORPAY_TEST_KEY_SECRET` | Test Mode Key Secret |
| `RAZORPAY_TEST_WEBHOOK_SECRET` | A new, separate Test Mode webhook secret |

Keep the existing `RAZORPAY_KEY_ID`, `RAZORPAY_KEY_SECRET`, and `RAZORPAY_WEBHOOK_SECRET` Live variables unchanged. Do not overwrite them with Test credentials. Save and let Render deploy.

The service-wide mode switch means Premium checkout and subscription status will run in Test Mode while this value is set. The app will display a TEST MODE notice.

## 4. Register a Test Mode webhook (optional for checkout callback tests)

In Razorpay Dashboard, remain in **Test Mode**, open **Account & Settings → Webhooks**, and add:

- URL: `https://jarvis-ai-backend-us.onrender.com/api/subscription/webhook`
- Secret: the exact value saved as `RAZORPAY_TEST_WEBHOOK_SECRET`
- Event: `order.paid`

Do not use the Live Mode webhook secret for Test Mode.

## 5. Test in the Android app

1. Install the JARVIS APK.
2. Open JARVIS and sign in with Google.
3. Open Premium / Subscription.
4. Select a plan and complete checkout using Razorpay's official Test Mode payment credentials/instruments from its dashboard documentation.
5. Check that the backend verifies the payment and that Premium becomes active in Test Mode.
6. Restart JARVIS and use **Restore / Check Premium** to confirm the test subscription is read back from the test-only tables.

No real money should be charged in Test Mode. Do not use a real customer payment method to test.

## 6. Return to Live Mode later

After testing and once Razorpay enables Live Mode:

1. Change `JARVIS_RAZORPAY_MODE` to `live`.
2. Confirm the existing `RAZORPAY_KEY_ID`, `RAZORPAY_KEY_SECRET`, and `RAZORPAY_WEBHOOK_SECRET` contain Live credentials.
3. Save and let Render deploy.
4. Confirm `/health` reports `razorpayMode: "live"` and `razorpayLiveConfigured: true`.

Test subscription records remain in the test-only tables and are never transferred into Live Premium. Do not manually copy test payments into Live entitlements.
