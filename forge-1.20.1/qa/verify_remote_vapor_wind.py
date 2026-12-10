"""Check resident plume motion when the viewed destination changes its wind or roof."""

import re
import sys
from pathlib import Path


def verify(work):
    client = work / "client"
    trace = (client / "console.log").read_text()
    states = [line for line in trace.splitlines() if line.startswith("QA_STATE ")]
    assert len(states) == 3 and all(
        "dimension=minecraft:the_nether" in state and "visible=0 focused=0 gl=0" in state
        for state in states
    ), states
    assert "OpenAL initialized on device No Output" in trace
    assert "QA client activations: 0" in (client / "focus-audit.log").read_text()

    roofs = dict(re.findall(r"OPTICS_VAPOR_ROOF (\S+) fire=(\d+) columns=2304", trace))
    east, west, covered = "vapor-eastward", "vapor-westward", "vapor-covered"
    assert roofs == {east: "76", west: "76", covered: "81"}, roofs
    density = {phase: (int(mass), float(x)) for phase, mass, x in
               re.findall(r"OPTICS_VAPOR_GPU (\S+) slot=\d+ mass=(\d+) x=([\d.]+)", trace)}
    assert {east, west} <= density.keys(), density
    east_mass, east_x = density[east]
    west_mass, west_x = density[west]
    covered_mass, _ = density.get(covered, (0, 0.0))
    assert east_mass > 70 and west_mass > 70 and east_x - west_x > 6, density
    assert covered_mass < west_mass * 0.25, density
    print(f"Wind reversal moved the plume centroid {east_x - west_x:.1f} blocks. "
          f"The glass roof reduced density above the fire from {west_mass} to {covered_mass}.")


if __name__ == "__main__":
    verify(Path(sys.argv[1]))
