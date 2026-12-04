"""Boot a throwaway dedicated server with a set of mods, run some commands, stop it, and summarise the log.

usage: servertest.py <config.json>
config: {
  "dir": server folder (created; its mods/ and world/ are replaced each run),
  "launch": [command line, run inside dir],
  "jvm_args_file": optional name of a file to write "jvm_args" into (NeoForge/Forge user_jvm_args.txt),
  "jvm_args": ["-Xmx3G", ...],
  "mods": [jar paths copied into mods/],
  "commands": [[seconds to wait first, "console command"], ...],
  "run_seconds": extra seconds after the last command before stopping,
  "port": server port
}
Everything happens inside dir. The selftest flag (-Dmcaai.selftest=true) makes MCA AI Expansion load every class it
hooks right after start, so hook problems show up in this log.
"""
import json
import os
import re
import shutil
import subprocess
import sys
import time


def main():
    cfg = json.load(open(sys.argv[1], encoding="utf-8"))
    d = cfg["dir"]
    os.makedirs(d, exist_ok=True)
    mods = os.path.join(d, "mods")
    shutil.rmtree(mods, ignore_errors=True)
    os.makedirs(mods)
    for j in cfg["mods"]:
        shutil.copy2(j, mods)
    for w in ("world", "logs", ".mixin.out", "crash-reports"):
        shutil.rmtree(os.path.join(d, w), ignore_errors=True)
    open(os.path.join(d, "eula.txt"), "w").write("eula=true\n")
    open(os.path.join(d, "server.properties"), "w").write(
        "server-port=%d\nonline-mode=false\nlevel-type=minecraft\\:flat\ngenerate-structures=false\nspawn-protection=0\n"
        "view-distance=4\nsimulation-distance=4\nmotd=mca-ai test\nenable-rcon=false\nspawn-monsters=false\n" % cfg.get("port", 25599))
    if cfg.get("jvm_args_file"):
        open(os.path.join(d, cfg["jvm_args_file"]), "w").write("\n".join(cfg.get("jvm_args", [])) + "\n")
    log = open(os.path.join(d, "console.log"), "w", encoding="utf-8", errors="replace")
    p = subprocess.Popen(cfg["launch"], cwd=d, stdin=subprocess.PIPE, stdout=log, stderr=subprocess.STDOUT, text=True)
    console = os.path.join(d, "console.log")
    start = time.time()
    done = False
    while time.time() - start < cfg.get("boot_timeout", 900):
        time.sleep(3)
        if p.poll() is not None:
            break
        t = open(console, encoding="utf-8", errors="replace").read()
        if re.search(r"Done \(\d", t):
            done = True
            break
    print("booted" if done else "DID NOT BOOT", "after %.0f s" % (time.time() - start), flush=True)
    if done:
        for wait, cmd in cfg.get("commands", []):
            time.sleep(wait)
            if p.poll() is not None:
                break
            p.stdin.write(cmd + "\n")
            p.stdin.flush()
        time.sleep(cfg.get("run_seconds", 30))
        if p.poll() is None:
            p.stdin.write("stop\n")
            p.stdin.flush()
    try:
        p.wait(timeout=180)
    except subprocess.TimeoutExpired:
        p.kill()
        print("killed after stop timeout")
    log.close()
    summarise(d)


def summarise(d):
    texts = []
    for f in ("console.log", os.path.join("logs", "latest.log"), os.path.join("logs", "debug.log")):
        path = os.path.join(d, f)
        if os.path.exists(path):
            texts.append(open(path, encoding="utf-8", errors="replace").read())
    t = "\n".join(texts)
    seen = set()

    def show(title, pattern, limit=40):
        lines = [l for l in t.splitlines() if re.search(pattern, l)]
        out = []
        for l in lines:
            k = re.sub(r"^\[[^\]]*\]\s*", "", l)[:300]
            if k not in seen:
                seen.add(k)
                out.append(k)
        print("== %s: %d" % (title, len(out)))
        for l in out[:limit]:
            print("   " + l)

    show("selftest", r"\[selftest\]")
    show("our log lines", r"MCA AI Expansion/|\[MCA AI Expansion\]", 20)
    show("mixin problems", r"(?i)mixin.*(error|fail|could not|invalid|mismatch|not find|exception)|InvalidInjection|InjectionError")
    show("errors/exceptions", r"(?i)(/ERROR\]|exception|caused by)(?!.*(refmap|DataFixer|data fixer))", 40)
    crash = os.path.join(d, "crash-reports")
    if os.path.isdir(crash) and os.listdir(crash):
        print("== CRASH REPORTS:", os.listdir(crash))


if __name__ == "__main__":
    main()
