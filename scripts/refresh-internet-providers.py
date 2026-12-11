"""Refresh the bundled Iranian provider ranges from IPtoASN (PDDL 1.0)."""

from collections import defaultdict
from contextlib import closing
from gzip import GzipFile
from ipaddress import ip_address
from pathlib import Path
from shutil import copyfile
from urllib.request import Request, urlopen


DATA_URL = "https://iptoasn.com/data/ip2asn-combined.tsv.gz"
ROOT = Path(__file__).resolve().parents[1]
WINDOWS = ROOT / "windows/Assets/InternetProviders"
ANDROID = ROOT / "android/app/src/main/assets/internet_providers"


def main():
    catalog = (WINDOWS / "providers.tsv").read_text(encoding="utf-8")
    providers = {
        asn.encode("ascii"): provider
        for line in catalog.splitlines()
        if line and not line.startswith("#")
        for provider, _, _, _, asns, _ in [line.split("\t")]
        for asn in asns.split(",")
    }
    ranges = defaultdict(list)
    with closing(urlopen(Request(DATA_URL, headers={"User-Agent": "Mozilla/5.0"}), timeout=45)) as response, GzipFile(fileobj=response) as data:
        for row in data:
            first, last, asn, country, _ = row.split(b"\t", 4)
            if country != b"IR" or asn not in providers:
                continue
            start, end = ip_address(first.decode("ascii")), ip_address(last.decode("ascii"))
            ranges[start.version].append((int(start), int(end), providers[asn]))

    present = {provider for entries in ranges.values() for _, _, provider in entries}
    missing = set(providers.values()) - present
    if missing:
        raise RuntimeError(f"No ranges for: {', '.join(sorted(missing))}")

    lines = ["# Start IP\tEnd IP\tProvider"]
    for size, version in ((4, 4), (16, 6)):
        merged = []
        for start, end, provider in sorted(ranges[version]):
            if merged and start <= merged[-1][1]:
                raise RuntimeError("Overlapping IPtoASN ranges")
            if merged and start == merged[-1][1] + 1 and provider == merged[-1][2]:
                previous_start, _, previous_provider = merged.pop()
                start, provider = previous_start, previous_provider
            merged.append((start, end, provider))
        for start, end, provider in merged:
            first = ip_address(start.to_bytes(size, "big"))
            last = ip_address(end.to_bytes(size, "big"))
            lines.append(f"{first}\t{last}\t{provider}")

    (WINDOWS / "ranges.tsv").write_text("\n".join(lines) + "\n", encoding="utf-8", newline="\n")
    for filename in ("providers.tsv", "ranges.tsv"):
        copyfile(WINDOWS / filename, ANDROID / filename)
    print(f"{len(present)} providers, {len(lines) - 1} IPv4/IPv6 ranges")


if __name__ == "__main__":
    main()
