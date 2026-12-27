# JARVIS Razorpay Live Payments

The backend supports an explicit Test Mode (JARVIS_RAZORPAY_MODE=test) and Live Mode (JARVIS_RAZORPAY_MODE=live). Test Mode uses separate Razorpay test credentials and isolated Supabase tables; it cannot write to Live Premium subscriptions. The default remains Live Mode.

## What the current Premium plans charge

- 1 Month: INR 21, one-time payment, 30 days of access.
- 1 Year: INR 49, one-time payment, 365 days of access.
- Lifetime: INR 99, one-time payment, no expiry.

These are not recurring subscriptions and do not auto-renew.

## 1. Activate the Razorpay merchant account

1. Sign in to the Razorpay Dashboard for the merchant account that will receive the money.
2. Finish the merchant onboarding/KYC and bank account verification. Complete the app/website details requested by Razorpay.
3. Wait until Razorpay enables Live Mode and Live API key generation for the account.

## 2. Generate Live API keys

1. Switch the Razorpay Dashboard to **Live Mode**.
2. Open **Account & Settings → API Keys → Generate Key**.
3. Keep the downloaded Key ID and Key Secret private.
4. Confirm the Key ID begins with \`rzp_live_\`. A \`rzp_test_\` key will be rejected by this backend.

Never place the Key Secret in the Android project, APK, GitHub, a screenshot, or a chat message.

## 3. Configure the production Render service

The fresh-install JARVIS app uses:

- Service: \`jarvis-ai-backend-us\`
- Base URL: \`https://jarvis-ai-backend-us.onrender.com\`
- Webhook URL: \`https://jarvis-ai-backend-us.onrender.com/api/subscription/webhook\`

In Render, open that service → **Environment** and add/update these variables:

| Variable | Value |
| --- | --- |
| \`RAZORPAY_KEY_ID\` | Live Mode Key ID (\`rzp_live_...\`) |
| \`RAZORPAY_KEY_SECRET\` | Live Mode Key Secret |
| \`RAZORPAY_WEBHOOK_SECRET\` | The separate secret you choose when creating the webhook |
| \`SUPABASE_URL\` | Your Supabase project URL |
| \`SUPABASE_SERVICE_ROLE_KEY\` | Supabase service-role key; keep it server-side only |
| \`JARVIS_CLIENT_TOKEN\` | Keep the existing configured value |

Do not replace unrelated Render variables. Save the changes and let Render redeploy.

## 4. Apply the Supabase schema

1. Open Supabase → SQL Editor for the database used by the JARVIS backend.
2. Run the complete latest \`backend/SUPABASE_SCHEMA.sql\` from this repository.
3. This creates/updates the account and payment tables plus \`jarvis_activate_payment\`, an atomic, idempotent SQL function. It prevents duplicate app callbacks/webhook deliveries from extending the same paid order more than once.
4. Keep Row Level Security enabled. Do not add public read/write policies for the payment tables or expose the service-role key to the APK.

## 5. Register the Razorpay webhook

In the Razorpay Dashboard, switch to **Live Mode** and open **Account & Settings → Webhooks**.

Create a webhook with:

- Webhook URL: \`https://jarvis-ai-backend-us.onrender.com/api/subscription/webhook\`
- Secret: create a strong, unique secret and save the exact same value in Render as \`RAZORPAY_WEBHOOK_SECRET\`.
- Active event: \`order.paid\`.

The webhook handler verifies the HMAC signature against the raw request bytes before reading or processing the event. Duplicate deliveries are safe: payment activation is idempotent in Supabase.

## 6. Capture and activate Premium

Enable automatic payment capture in Razorpay Dashboard if available for the account. The backend still checks the actual payment status and attempts server-side capture if a payment is only \`authorized\`.

The app sends the order ID, payment ID and Checkout signature to the backend. The backend verifies the signature, fetches the payment from Razorpay, confirms the amount/currency/order, and only then calls the Supabase activation function. A successful Checkout screen alone never unlocks Premium.

## 7. Verify deployment configuration

Open:

- \`https://jarvis-ai-backend-us.onrender.com/health\`

The health response reports only booleans, not credential values. \`razorpayLiveConfigured\`, \`razorpayWebhookConfigured\`, and \`subscriptionStoreConfigured\` should all be true after the Render variables are saved and the service has redeployed.

## Important

- Live charges deduct real customer money. Do not use your own/customer account to make a test transaction when you asked for Live Mode.
- Do not send the Key Secret, webhook secret, Supabase service-role key or JARVIS client token in chat.
- If Razorpay has not activated Live Mode or does not offer Live API key generation, contact Razorpay onboarding/support; this repository cannot bypass merchant verification.
