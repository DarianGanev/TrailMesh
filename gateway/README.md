# Online public reports

This is a pilot gateway for a small group of testers. Both apps start in Offline only mode. Nearby and private messages work independently.

## Run locally

With Python 3.11 or newer, run these commands from the repository root.

```sh
python -m pip install -r tools/protocol/requirements.txt
python -m unittest tools.protocol.test_report.FeedTests
python -m gateway.reports
```

The server listens on 127.0.0.1 port 8787. It stores signed public reports in ~/trailmesh-public.sqlite. For phones, put the service behind an HTTPS reverse proxy with a trusted certificate. Forward /v1/reports without redirects, preserve the TrailMesh-Feed response header, enforce an 8192-byte POST limit and rate-limit connections. Keep the listener private. Use synthetic data for tests. The pilot has no user accounts, moderation or publisher revocation.

## Check with two phones

Before building, set `reportGateway` in `apps/shared/guides/services.json` to your HTTPS origin. It ships empty. Without a gateway, public exchange still works through Nearby.

1. Choose **Settings → Internet access → Wi-Fi only** on both phones. On phone A, save a synthetic public report. In its details expand **Publish online** and tap **Publish this report**. The report location, time, note and signing key become public. The server sees the connection IP.
2. On phone B, leave Nearby stopped. With Wi-Fi off, confirm the report is absent. Reconnect to Wi-Fi and keep the map open. Check that the report appears and that another refresh adds no duplicate.
3. Switch to airplane mode and restart. Find the report in the same map region. A downloaded copy cannot initiate further Nearby forwarding. An existing Nearby copy retains its forwarding budget.
4. Only with permission to use cellular data, choose **Wi-Fi and mobile data** and repeat with Wi-Fi off. Restore **Offline only** afterwards.

Internet access also controls the national map and forecast. Existing map downloads have their own network behavior. No report history is uploaded automatically. A download fetches the latest 32 unexpired submissions across the service without sending route coordinates. Older entries may be missed. Expired entries are pruned on access. The database accepts up to 4096 active reports, with at most 20 per signing key. Stored signatures establish authorship, not accuracy.
