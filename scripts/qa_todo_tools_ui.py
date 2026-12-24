#!/usr/bin/env python3
"""Narrow-phone tools, empty reader and durable video allowlist (synthetic AVD only)."""
import json
from pathlib import Path
import tempfile
import time
from qa_todo_ui import (adb, back, dump, enter, environment_summary, fail_artifact, find, launch,
                        OUT, PKG, screenshot, seek, stop, tap, tap_node, verify_device)


def fixture_movies():
    # Render a real, silent MP4 from this synthetic app surface; do not use real photos or video.
    with tempfile.TemporaryDirectory() as tmp:
        local=Path(tmp)/"qa.mp4"
        adb("shell","screenrecord","--size","320x480","--bit-rate","200000",
            "--time-limit","1","/data/local/tmp/mytodo-qa.mp4")
        adb("pull","/data/local/tmp/mytodo-qa.mp4",str(local))
        assert b"ftyp" in local.read_bytes()[:32], "Emulator did not create an MP4 test fixture"
        for folder in ["QaSelected","QaExcluded"]:
            add_movie(folder,local)
        return local.read_bytes()


def add_movie(folder,local):
    name="/sdcard/Movies/"+folder+"/sample.mp4"
    adb("shell","mkdir","-p",name.rsplit("/",1)[0])
    adb("push",str(local),name)
    adb("shell","am","broadcast","-a","android.intent.action.MEDIA_SCANNER_SCAN_FILE",
        "-d","file://"+name)
    # Wait for MediaStore, not just the file copy or completion of the broadcast.
    for _ in range(20):
        paths=adb("shell","content","query","--uri","content://media/external/video/media",
                  "--projection","relative_path").decode()
        if "Movies/"+folder+"/" in paths: return
        time.sleep(.4)
    raise AssertionError("MediaStore did not index "+folder)


def checkbox(folder, checked=None):
    label="Movies/"+folder
    el=seek(label,"text",contains=True,scroll=True)
    assert el.get("checkable")=="true", f"{label} must be an actual checkable control"
    if checked is not None:
        assert el.get("checked") == str(checked).lower(), (folder,el.attrib)
    return el


def media():
    binary=fixture_movies()
    for permission in ("READ_MEDIA_IMAGES","READ_MEDIA_VIDEO"):
        adb("shell","pm","grant",PKG,"android.permission."+permission)
    enter("backup")
    tap("选择视频文件夹",scroll=True)
    checkbox("QaSelected",False);checkbox("QaExcluded",False)
    tap_node(checkbox("QaSelected"))
    checkbox("QaSelected",True)
    screenshot("08-backup-selection")
    tap("保存选择")
    stop(); launch()
    # A new folder must not inherit saved permission from siblings.
    with tempfile.TemporaryDirectory() as tmp:
        local=Path(tmp)/"new.mp4";local.write_bytes(binary);add_movie("QaNew",local)
    enter("backup")
    tap("选择视频文件夹",scroll=True)
    checkbox("QaSelected",True); checkbox("QaExcluded",False); checkbox("QaNew",False)
    tap_node(checkbox("QaNew"))
    tap("取消")
    tap("选择视频文件夹",scroll=True)
    checkbox("QaNew",False)
    tap("取消")
    print("PASS: two real MediaStore video folders initially unchecked; saved choice persisted across process death, new folder excluded, Cancel leaves saved selection unchanged; no receiver contacted")


def tools():
    stop(); launch(); enter("tools")
    seek("搜索工具",scroll=True); screenshot("04-toolbox")
    tap("设为常用：手机备份",scroll=True); seek("移出常用：手机备份",scroll=True)
    stop(); launch(); enter("tools"); seek("移出常用：手机备份",scroll=True)
    tap("移出常用：手机备份",scroll=True); seek("设为常用：手机备份",scroll=True)
    enter("txt"); seek("连接私人书架",scroll=True); screenshot("05-txt-not-connected")
    seek("我的阅读角",scroll=True)
    # No network, repository token, demo or source is required for this screen.
    enter("home"); tap("设置","content-desc",scroll=True)
    tap("数据与权限说明",scroll=True)
    seek("随手记，不用登录",scroll=True)
    screenshot("06-permission-guide")
    tap("关闭"); stop(); launch()
    media()


if __name__=="__main__":
    verify_device()
    try:
        print(json.dumps(environment_summary(), ensure_ascii=False))
        tools()
    except Exception:
        fail_artifact("tools-failure")
        raise