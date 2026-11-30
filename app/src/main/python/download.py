import yt_dlp
import json


def download(quickjs_bin: str, video_id: str) -> str:
    opts = {"format": "bestaudio", "js_runtimes": {"quickjs": {"path": quickjs_bin}}}

    return json.dumps(
        yt_dlp.YoutubeDL(opts).extract_info(video_id, download=False), indent=4
    )


def video_url(quickjs_bin: str, video_id: str, max_height: int = 1080) -> str:
    """Spewtify：播放畫面背景用的 MV 純影像串流網址（max_height 以下最高畫質）。
    MV 要裁切成直的鋪滿手機畫面（只留中間、放大），畫質太低會很糊：Wi-Fi 1080p、行動網路 720p。
    優先 H.264（手機都能硬體解碼），其次 VP9；不用 AV1（舊手機解不動）。"""
    h = int(max_height)
    opts = {
        # 18＝360p 一般 mp4（影像＋聲音一起，最常有、手機都能播；聲音在 App 裡是靜音）當最後備用
        "format": (
            f"bestvideo[height<={h}][vcodec^=avc1]/bestvideo[height<={h}][vcodec^=vp09]/"
            f"bestvideo[height<={h}][vcodec^=vp9]/bestvideo[height<={h}][vcodec!^=av01]/18/worstvideo/worst"
        ),
        "js_runtimes": {"quickjs": {"path": quickjs_bin}},
        "noplaylist": True,
        "quiet": True,
    }
    info = yt_dlp.YoutubeDL(opts).extract_info(video_id, download=False)
    return info.get("url") or ""


def upgrade(package_name):
    try:
        import ensurepip

        ensurepip.bootstrap()
    except Exception as e:
        print(f"Error running ensurepip: ${e}")

    try:
        import pip
        from pip._internal import main as pip_main

        pip_main(["install", "--upgrade", package_name])
        print(f"Successfully upgraded {package_name}")
    except Exception as e:
        print(f"Error upgrading package {package_name}: {e}")
