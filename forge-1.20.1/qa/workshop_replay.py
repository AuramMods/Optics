"""Run one workshop scene in Auram's hidden, muted, selective shader harness."""
import argparse
from pathlib import Path
import subprocess
import sys

p = argparse.ArgumentParser(description=__doc__)
for key in ("pack","world","jar","qa-jar","probe","java","work"):
    p.add_argument("--"+key, required=True,type=Path)
p.add_argument("scene", type=Path)
p.add_argument("--mod",type=Path,action="append",default=[])
p.add_argument("--resource-pack",type=Path,action="append",default=[])
p.add_argument("--config",type=Path,action="append",default=[])
p.add_argument("--java-option",action="append",default=[])
p.add_argument("--size",default="1280x720")
p.add_argument("--seconds",type=int,default=2)
a=p.parse_args()
scene=a.scene.resolve()
mc=a.pack/"minecraft"
cmd=[sys.executable,a.pack/"tools/aurambliss-qa/run.py",a.pack,a.world,"--work",a.work,"--java",a.java,
     "--shader",mc/"shaderpacks/AuramBliss","--options",mc/"shaderpacks/AuramBliss.txt","--probe",a.probe,
     "--no-dh","--lifecycle",scene,"--size",a.size,"--near-distance","4","--heap","3g","--seconds",str(a.seconds),
     "--command-gap","0.35","--timeout","720"]
for mod in [mc/"mods/gla-1.0.1.jar",a.jar,a.qa_jar,*a.mod]:
    cmd.extend(["--mod",mod])
for pack in a.resource_pack:
    cmd.extend(["--resource-pack",pack])
for config in a.config:
    cmd.extend(["--config",config])
cmd.extend("--java-option="+flag for flag in a.java_option)
subprocess.run(cmd,check=True)
