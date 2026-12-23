#!/usr/bin/env python3
"""Validate the packaged plugin's offline startup and Java 21 contract."""
from pathlib import Path
import re
import sys
from zipfile import BadZipFile, ZipFile


def verify(path):
    with ZipFile(path) as jar:
        names = set(jar.namelist())
        required = {"dev/cim/paper/CimPlugin.class", "dev/cim/paper/LayerCommands.class", "plugin.yml"}
        if required - names:
            raise ValueError(f"missing engine files: {required - names}")
        for name in names:
            if name.startswith(("dev/f2v/", "dev/cim/f2v/", "dev/cim/hud/", "dev/cim/keys/",
                                "f2v/", "hud/", "org/objectweb/asm/")):
                raise ValueError(f"unexpected embedded payload: {name}")
        if re.search(r"(?m)^libraries\s*:", jar.read("plugin.yml").decode()):
            raise ValueError("plugin startup still requests a dependency resolver")
        for name in sorted(names):
            if name.endswith(".class"):
                data = jar.read(name)
                if (len(data) < 8 or data[:4] != bytes.fromhex("cafebabe")
                        or not 45 <= int.from_bytes(data[6:8], "big") <= 65):
                    raise ValueError("not Java 21 compatible: " + name)
    print("plugin artifact: engine only, no startup resolver, Java 21: PASS")


if __name__ == "__main__":
    try:
        verify(Path(sys.argv[1]))
    except (BadZipFile, OSError, ValueError, KeyError, IndexError) as error:
        raise SystemExit("plugin artifact FAIL: " + str(error))
