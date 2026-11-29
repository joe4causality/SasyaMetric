"""Render scenes of the video page to MP4 (one file per scene) with headless Chrome + ffmpeg."""
import asyncio, base64, os, subprocess, sys, time, json
from playwright.async_api import async_playwright

ROOT = os.path.dirname(os.path.abspath(__file__))
FPS = 30

async def open_page(p):
    b = await p.chromium.launch(executable_path="/usr/bin/google-chrome",
                                args=["--no-sandbox", "--use-angle=swiftshader", "--enable-unsafe-swiftshader", "--allow-file-access-from-files", "--disable-web-security"])
    pg = await b.new_page(viewport={"width": 1920, "height": 1080})
    pg.on("console", lambda m: print("console:", m.text) if m.type in ("error", "warning") else None)
    pg.on("pageerror", lambda e: print("pageerror:", e))
    await pg.goto("http://127.0.0.1:8765/index.html")
    info = await pg.evaluate("loadAll()")
    print("loaded", info, flush=True)
    return b, pg

async def stills(names_times, out_dir):
    async with async_playwright() as p:
        b, pg = await open_page(p)
        for name, t in names_times:
            url = await pg.evaluate(f"renderFrame({json.dumps(name)}, {t})")
            path = f"{out_dir}/{name}_{t:06.2f}.jpg"
            open(path, "wb").write(base64.b64decode(url.split(",", 1)[1]))
            print(path, flush=True)
        await b.close()

async def video(name, out, start=0.0, end=None):
    async with async_playwright() as p:
        b, pg = await open_page(p)
        dur = dict(await pg.evaluate("sceneList()"))[name]
        end = dur if end is None else end
        n = int(round((end - start) * FPS))
        tmp = out[:-4] + ".part.mp4"
        ff = subprocess.Popen(["ffmpeg", "-y", "-loglevel", "error", "-f", "image2pipe", "-framerate", str(FPS), "-c:v", "mjpeg", "-i", "-",
                               "-c:v", "libx264", "-preset", "veryfast", "-crf", "18", "-pix_fmt", "yuv420p", "-r", str(FPS), "-movflags", "+faststart", tmp],
                              stdin=subprocess.PIPE)
        t0 = time.time()
        for i in range(n):
            url = await pg.evaluate(f"renderFrame({json.dumps(name)}, {start + i / FPS})")
            ff.stdin.write(base64.b64decode(url.split(",", 1)[1]))
            if i % 60 == 0: print(f"{name}: frame {i}/{n} {time.time() - t0:.0f}s", flush=True)
        ff.stdin.close(); rc = ff.wait()
        await b.close()
        if rc == 0: os.replace(tmp, out); print(f"{out}: {n} frames in {time.time() - t0:.0f}s")
        else: print("ffmpeg failed", rc)

if __name__ == "__main__":
    cmd = sys.argv[1]
    if cmd == "stills":
        out = sys.argv[2]; os.makedirs(out, exist_ok=True)
        pairs = [(a.split("@")[0], float(a.split("@")[1])) for a in sys.argv[3:]]
        asyncio.run(stills(pairs, out))
    elif cmd == "video":
        asyncio.run(video(sys.argv[2], sys.argv[3], *(float(x) for x in sys.argv[4:])))
