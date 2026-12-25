# BankShield payment gateway (MVP)

Receives a payment before core banking (CBS), scores it, records the decision, and sends only cleared payments to CBS.

```
Channel server -> Spring Cloud Gateway -> BankShield -> CBS (FLEXCUBE)
                                             |-> extra customer check
                                             |-> fraud analyst, then a second person for large amounts
```

> **Status: learning project and MVP, not production software.** All data is made up. The core banking call is a placeholder, and the scoring points are not calibrated on real fraud. Do not put it in front of live payments without your bank's own security, legal and compliance review.

## Run the demo

Needs JDK 21 and Maven 3.6.3 or later.

```
mvn verify
java -jar target/bankshield-gateway.jar --spring.profiles.active=demo
```

Open http://localhost:8085. The demo uses an in-memory database, a stand-in CBS and made-up customers. `deploy/BankShield.postman_collection.json` has the same calls for Postman.

## Decisions

| Decision | When | What happens |
|---|---|---|
| ALLOW | Score 0 to 29 | Sent to CBS at once |
| STEP_UP | Score 30 to 59 | Waits for an extra customer check, 10 minutes at most |
| HOLD | Score 60 or more | Waits for an analyst; from ₹2,00,000 a different person must also approve |
| REJECT | Fraud-list payee, channel switched off, or over the payment limit | Never sent |

The score adds points for a new payee, new device, unusual amount, remote-access app, many payers to one payee, and unusual hour or city. An isolation forest, trained on the customer's own past payments, adds up to 20 points. The score alone never rejects a payment. Points and limits are in `application.yml`; change `rules.version` whenever you change them.

If scoring fails, only payments up to ₹10,000 to a payee known for 90 days go through. The rest are held.

## API

| Call | Role |
|---|---|
| `POST /api/v1/payments` | CHANNEL |
| `GET /api/v1/payments/{id}` | CHANNEL |
| `POST /api/v1/payments/{id}/step-up` with `{"passed": true}` | CHANNEL, internal only |
| `GET /api/v1/cases?status=HELD`, `GET /api/v1/cases/{id}` | ANALYST, APPROVER |
| `POST /api/v1/cases/{id}/decision` with `{"action": "RELEASE", "reason": "..."}` | ANALYST |
| `POST /api/v1/cases/{id}/approval` with `{"approve": true}` | APPROVER |
| `GET /api/v1/audit/verify` | ANALYST, APPROVER |

A finished payment returns 200. A pending one returns 202. After a timeout, repeat the call with the **same** `paymentId`; it cannot debit twice from BankShield's side.

## Put it in front of FLEXCUBE

1. **Map the CBS call.** The paths and fields in `cbs/HttpCbsClient.java` are placeholders. Replace them with the bank's FLEXCUBE service, including how it reports "posted", "refused" and "not found".
2. **Confirm CBS refuses a repeated payment ID.** Until that is proven, leave `resend-when-no-record: false`. Payments CBS has no record of then stay in `CBS_UNKNOWN` for staff to check.
3. **Create the tables.** Run `schema.sql` in a separate Oracle schema. BankShield does not touch FLEXCUBE tables.
4. **Load the data.** Fill `bs_customer`, `bs_history` (90 days), `bs_beneficiary`, `bs_device` and `bs_blocked_beneficiary` from the bank's systems. Without them, customers are unknown and every payment is held.
5. **Set the environment variables** below and start without the demo profile.
6. **Add the route** in `deploy/gateway-route.yml` to the bank's Spring Cloud Gateway.
7. **Close the side door.** Firewall CBS so channels can reach it only through BankShield.

| Variable | Value |
|---|---|
| `BANKSHIELD_DB_URL`, `_DB_USER`, `_DB_PASSWORD` | Oracle connection |
| `BANKSHIELD_CBS_URL`, `_CBS_TOKEN` | CBS service, https only |
| `BANKSHIELD_CHANNEL_USER`, `_CHANNEL_HASH` | Gateway login; the hash starts with `{bcrypt}` |
| `BANKSHIELD_ANALYST_USER`, `_ANALYST_HASH` | Analyst login |
| `BANKSHIELD_APPROVER_USER`, `_APPROVER_HASH` | Approver login |

## Rules that keep money safe

- No decision stored means no call to CBS.
- A payment is marked SENDING before the call, and only one server can mark it.
- An unclear CBS answer becomes `CBS_UNKNOWN`. BankShield then asks CBS what happened. It does not send again.
- Each status change and its audit entry are saved together. Each audit entry carries a hash of the one before it. Someone with full database access could still rebuild the whole chain, so copy the latest hash to a separate system daily.

## Not in this version

- NEFT and IMPS only, in INR. No UPI, RTGS or bulk files.
- The limit is per payment. There is no daily total, so many small payments are not caught by the limit.
- Staff log in with fixed accounts. Use the bank's single sign-on or mutual TLS before production.
- The points are starting values, not calibrated on real fraud. Run on copied traffic, without blocking, before going live.
- No customer messages, regulator reports or load test.

## Licence and names

Apache License 2.0, see `LICENSE`. It comes with no warranty. This is an independent project. It is not affiliated with or endorsed by Oracle, any bank or any regulator. FLEXCUBE is a trademark of Oracle.
