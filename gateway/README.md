# Online public reports

This is a pilot gateway for a small group of testers. Both apps start in Offline only mode. Nearby and private messages work independently.

## Run locally

From the repository root with Python 3.11 or newer and Git Bash or a POSIX shell, run

```sh
bash tools/restore-python-tools.sh
python -m pip install -r tools/protocol/requirements.txt
python -m unittest discover -s tools/protocol -p test_gateway.py
python -m gateway.reports
```

The server listens on 127.0.0.1 port 8787. It stores signed public reports in ~/trailmesh-public.sqlite. For phones, put the service behind an HTTPS reverse proxy with a trusted certificate. Forward /v1/reports without redirects, preserve the TrailMesh-Feed response header, enforce an 8192-byte POST limit and rate-limit connections. Keep the listener private. Use synthetic data for tests. The pilot has no user accounts, moderation or publisher revocation.

## Check with two phones

1. On phone A, save a new public report. In its details expand **Publish online**, choose **Wi-Fi only**, enter the HTTPS origin and tap **Publish this report**. Anyone with access to the feed can see its signed contents, including the location, time, note and public signing key. The server sees the connection IP.
2. On phone B, leave Nearby stopped. Open **Reports → Online reports** and check that downloads are disabled by default. Choose **Wi-Fi only** and try with Wi-Fi off, then on. Enter the same HTTPS origin and download twice. The second download should add no copies.
3. Switch to airplane mode and restart. Find the report in the same map region. A downloaded copy cannot initiate further Nearby forwarding. An existing Nearby copy retains its forwarding budget.
4. Only with permission to use cellular data, choose **Wi-Fi and mobile data** and repeat with Wi-Fi off. Restore **Offline only** afterwards.

The connection preference controls manual report transfers only. Existing map downloads have their own network behavior. No report history is uploaded automatically. A download fetches the latest 32 unexpired submissions across the service without sending route coordinates. Older entries may be missed. Expired entries are pruned on access. The database accepts up to 4096 active reports, with at most 20 per signing key. Stored signatures establish authorship, not accuracy.
