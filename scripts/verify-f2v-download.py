"""Check the config packet against a local integration server before acknowledging it."""
import hashlib
import io
import json
import sys
import urllib.request
import zipfile


def verify(url, digest):
    if url != "http://127.0.0.1:25580/cim-f2v-pack.zip":
        raise ValueError(f"Unexpected integration pack URL: {url!r}")
    # Never follow a server-supplied redirect or use a proxy for this local test.
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect())
    with opener.open(url, timeout=15) as response:
        data = response.read(250 * 1024 * 1024 + 1)
    if len(data) > 250 * 1024 * 1024 or hashlib.sha1(data).hexdigest() != digest:
        raise ValueError("Oversized download or SHA-1 mismatch with the push packet")
    with zipfile.ZipFile(io.BytesIO(data)) as pack:
        if pack.testzip() is not None:
            raise ValueError("Corrupt resource pack")
        meta = json.loads(pack.read("pack.mcmeta"))["pack"]
        if not meta["min_format"] <= [97, 1] <= meta["max_format"]:
            raise ValueError("Resource pack does not support 26.3")
    print(f"F2V download verified: {len(data)} bytes, SHA-1 {digest}", flush=True)


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args):
        return None


if __name__ == "__main__":
    verify(*sys.argv[1:])
