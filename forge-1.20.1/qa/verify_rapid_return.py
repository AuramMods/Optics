"""Compare actual server broadcasts with rendered snapshots from rapid-return.txt."""
from pathlib import Path
import re
import sys


def verify(work):
    log = (work / "console.log").read_text()
    broadcasts = re.findall(
        r"^\[[\d:]+\] \[Server thread/INFO\] \[minecraft/MinecraftServer\]: .*?\] (QA_\w+)$",
        log, re.MULTILINE,
    )
    assert broadcasts[-5:] == [
        "QA_START_ATUM", "QA_CROSSED_TO_NETHER", "QA_RETURNED_TO_ATUM",
        "QA_CROSSED_TO_NETHER_AGAIN", "QA_RETURNED_TO_ATUM_AGAIN",
    ], broadcasts

    snapshots = [dict(token.split("=", 1) for token in line.split()[1:])
                 for line in log.splitlines() if line.startswith("QA_STATE ")]
    visits = snapshots[-5:]
    atum, nether = "atum:atum", "minecraft:the_nether"
    assert [s["dimension"] for s in visits] == [atum, nether, atum, nether, atum], visits
    for s in visits:
        assert s["pack"] == "AuramBliss" and s["visible"] == s["focused"] == s["gl"] == "0", s
    assert "OpenAL initialized on device No Output" in log
    assert "QA client activations: 0" in (work / "focus-audit.log").read_text().splitlines()
    assert "QA_COMMAND_ERROR" not in log
    for failure in ("at me.cortex.voxy.server.LocalLodTerrain.close(",
                    "me.cortex.voxy.common.world.WorldEngine was not freed",
                    "Error shutting down renderer components"):
        assert failure not in log, failure
    print("Confirmed four server crossings and five matching AuramBliss snapshots with zero foreground activations.")


if __name__ == "__main__":
    verify(Path(sys.argv[1]))
