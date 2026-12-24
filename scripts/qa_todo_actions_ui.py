#!/usr/bin/env python3
"""Real user-facing smoke on an isolated emulator; no real accounts, records or signers."""
import hashlib
import json
import sqlite3
import subprocess
import tempfile
import time
import uuid
from pathlib import Path
from xml.etree import ElementTree as ET
from qa_todo_ui import (adb, back, dump, enter, fail_artifact, find, launch, OUT, PKG,
                        screenshot, seek, SERIAL, stop, tap, verify_device)

PREFS = "shared_prefs/soul.xml"


def state():
    # App remains idle while these three reads are taken. Support WAL and rollback journal.
    with tempfile.TemporaryDirectory() as folder:
        path = Path(folder)/"todo.db"
        for suffix in ("", "-wal", "-journal"):
            name = "databases/todo-actions.db"+suffix
            if suffix and subprocess.run(["adb","-s",SERIAL,"shell","run-as",PKG,"test","-s",name],
                                         capture_output=True).returncode:
                continue
            Path(str(path)+suffix).write_bytes(adb("exec-out","run-as",PKG,"cat",name))
        db = sqlite3.connect(str(path))
        try:
            return {"tasks":[json.loads(r[0]) for r in db.execute("SELECT payload FROM tasks ORDER BY seq DESC")],
                    "pending":[{"id":i,"task":json.loads(t)} for i,t in db.execute(
                        "SELECT eid,payload FROM events WHERE sent=0 ORDER BY seq")]}
        finally:
            db.close()


def write_pref(file, key, value):
    node = ET.Element("map")
    ET.SubElement(node, "string", {"name":key}).text = json.dumps(value)
    # Feed through adb push so a shell string can never eat the payload or misparse '>'.
    with tempfile.TemporaryDirectory() as d:
        p = Path(d)/"synthetic.xml"
        p.write_bytes(ET.tostring(node, encoding="utf-8", xml_declaration=True))
        adb("push", str(p), "/data/local/tmp/mytodo-synthetic-prefs.xml")
        data = adb("exec-out","cat","/data/local/tmp/mytodo-synthetic-prefs.xml")
        adb("shell","-T","run-as",PKG,"sh","-c", "'cat > "+file+"'", input=data)


def fixture(count):
    adb("shell","pm","clear",PKG)
    adb("shell","run-as",PKG,"mkdir","-p","shared_prefs")
    items = [{"id":f"30000000-0000-4000-8000-{i:012d}","title":"legacy done fixture "+str(i),
              "done":True} for i in range(1,count+1)]
    if count == 1:
        items.append({"id":"60000000-0000-4000-8000-000000000001","title":"legacy open fixture","done":False})
    write_pref(PREFS,"todo_local_tasks_v1",{"schema":1,"tasks":items})
    write_pref("shared_prefs/horizon_notes.xml","notes",
               [{"id":"synthetic-card","title":"card fixture","kind":"TRIAL","detail":"sample"}])
    launch()


def capture(title):
    tap("快速添加待办标题","content-desc",scroll=True)
    adb("shell","input","text",title.replace(" ","%s"))
    # The IME action itself should add the task; this path uses the visible Add control instead.
    tap("添加待办","content-desc",scroll=True)
    seek("回填待办结果："+title, "content-desc",scroll=True)


def result(title, status, note=None):
    tap("回填待办结果："+title,"content-desc",scroll=True)
    tap(status,scroll=True)
    if note:
        tap("备注（选填）",scroll=True)
        adb("shell","input","text",note.replace(" ","%s"))
        back()
        # A rotation used to dismiss the editor, losing a typed note and the
        # selected outcome. It must neither lose the draft nor auto-save it.
        adb("shell","settings","put","system","accelerometer_rotation",0)
        for orientation in (1,0):
            adb("shell","settings","put","system","user_rotation",orientation)
            time.sleep(1)
            seek("回填结果"); seek(note,scroll=True)
        assert seek(status,scroll=True).get("checked")=="true"
        before=next(t for t in state()["tasks"] if t["title"]==title)
        assert before["status"]=="OPEN" and before["note"]==""
    tap("保存",scroll=True)


def actions():
    launch()
    seek("快速添加待办标题","content-desc")
    screenshot("01-home-empty")
    enter("cocoon"); seek("记第一条线索",scroll=True)
    assert not any("认知差集与纠正线索" in n.get("text","") or
                   "100 条事实" in n.get("text","") for n in dump())
    screenshot("02-cocoon-empty")
    enter("home"); capture("01 freezer")
    assert not state()["pending"]
    result("01 freezer","未完成（不做了）","02 not enough room")
    snapshot = state()
    row = snapshot["tasks"][0]
    assert row["status"]=="CLOSED" and row["note"]=="02 not enough room" and snapshot["pending"][0]["task"]==row
    assert find(dump(),"回填待办结果：01 freezer", "content-desc") is None
    tap("行动历史 · 1",scroll=True); seek("01 freezer",prefix=True,scroll=True)
    screenshot("03-history-result")

    # Result is closed but not erased. Separately exercise a still-open, scheduled action.
    back()
    capture("03 plan tomorrow")
    tap("回填待办结果：03 plan tomorrow","content-desc",scroll=True)
    tap("设置行动计划日期：","content-desc",prefix=True,scroll=True)
    tap("明天"); tap("保存",scroll=True)
    tap("待办筛选：以后","content-desc",scroll=True)
    seek("回填待办结果：03 plan tomorrow","content-desc",scroll=True)
    screenshot("07-upcoming-plan")
    tap("待办筛选：未安排","content-desc",scroll=True)
    assert find(dump(),"回填待办结果：03 plan tomorrow","content-desc") is None
    tap("待办筛选：全部","content-desc",scroll=True)
    tap("搜索待办","content-desc",scroll=True); tap("搜索关键词","content-desc")
    adb("shell","input","text","impossiblefixture")
    tap("查找")
    seek("清除待办搜索","content-desc",scroll=True)
    assert find(dump(),"回填待办结果：03 plan tomorrow","content-desc") is None
    tap("清除待办搜索","content-desc",scroll=True)
    seek("回填待办结果：03 plan tomorrow","content-desc",scroll=True)

    fixture(1); seek("回填待办结果：legacy open fixture","content-desc",scroll=True)
    tap("行动历史 · 1",scroll=True); seek("legacy done fixture",prefix=True,scroll=True)
    seek("没有记录时间",contains=True,scroll=True)
    fixture(1500); capture("04 after cap"); result("04 after cap","已完成")
    snapshot = state()
    assert len(snapshot["tasks"])==1501 and len(snapshot["pending"])==1501
    assert snapshot["pending"][-1]["task"]["title"]=="04 after cap"
    stop(); launch(); seek("快速添加待办标题","content-desc")
    assert len(state()["pending"])==1501
    enter("cocoon"); tap("card fixture",contains=True,scroll=True)
    tap("把这条线索变成行动",scroll=True); tap("加入待办")
    tap("打开这条线索的行动",scroll=True); tap("已完成"); tap("保存")
    tap("打开这条线索的行动",scroll=True); seek("回填结果"); tap("取消")
    snapshot = state()
    rows = [r for r in snapshot["tasks"] if r.get("cocoonSource")=="synthetic-card"]
    assert len(rows)==1 and rows[0]["status"]=="DONE"
    digest = hashlib.md5(b"mytodo:cocoon:v1:synthetic-card").digest()
    assert rows[0]["id"]==str(uuid.UUID(bytes=digest,version=3))
    assert len(snapshot["pending"])==1502

    # Shell is not a trusted Think caller. A simple intent must never bypass confirmation,
    # disclose the matching action, or alter the task/outbox. This is a negative test only.
    adb("shell","am","start","-W","-n",PKG+"/com.z2846852.mysoul.LinkedActionActivity",
        "-a","com.z2846852.mytodo.CREATE_LINKED_ACTION","--es","source_kind","node",
        "--es","source_id","untrusted-fixture","--es","action_title","untrusted-fixture")
    time.sleep(.5)
    assert state()==snapshot and find(dump(),["新建 My Todo 行动","untrusted-fixture"]) is None
    print("PASS: offline capture, closed-with-note, history, no fictitious time, 1501 durable "
          "results, one exact Cocoon ID on reopen, unauthorized Think caller rejected")


if __name__=="__main__":
    verify_device()
    try:
        actions()
    except Exception:
        fail_artifact("actions-failure")
        raise