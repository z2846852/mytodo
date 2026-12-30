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


def write_pref(file, key, value, extra=None):
    node = ET.Element("map")
    for k,v in {key:value, **(extra or {})}.items():
        ET.SubElement(node, "string", {"name":k}).text = json.dumps(v)
    # Feed through adb push so a shell string can never eat the payload or misparse '>'.
    with tempfile.TemporaryDirectory() as d:
        p = Path(d)/"synthetic.xml"
        p.write_bytes(ET.tostring(node, encoding="utf-8", xml_declaration=True))
        adb("push", str(p), "/data/local/tmp/mytodo-synthetic-prefs.xml")
        data = adb("exec-out","cat","/data/local/tmp/mytodo-synthetic-prefs.xml")
        adb("shell","-T","run-as",PKG,"sh","-c", "'cat > "+file+"'", input=data)


def staged_evidence(original, event, linked_id):
    """Read only the synthetic QA app's private offline intake; never access a real Diary."""
    path="no_backup/cocoon-graph-intake-v1"
    for _ in range(25):
        try:
            names=adb("shell","run-as",PKG,"ls",path).decode().split()
        except subprocess.SubprocessError:
            names=[]
        for name in names:
            # AtomicFile may briefly expose a new temp alongside the immutable snapshot.
            if not (name.endswith(".json") and len(name)==69):
                continue
            raw=adb("exec-out","run-as",PKG,"cat",path+"/"+name)
            envelope=json.loads(raw)
            assert envelope["schema"]==1 and envelope["kind"]=="cocoon.graph-intake"
            payload=envelope["payload_json"]
            digest=hashlib.sha256(payload.encode("utf-8")).hexdigest()
            assert envelope["sha256"]==digest and name==digest+".json"
            body=json.loads(payload)
            if not body["notes"]: continue
            assert body["source_app"]=="com.z2846852.mytodo"
            assert body["notes"]==original, body["notes"]
            assert body["reactions"]=={"schema":1,"events":[event]}
            assert body["confirmed_reactions"]=={"schema":1,"events":[]}
            assert body["remote_history_seen"] is False
            assert body["linked_actions"]==[{"card_id":"synthetic-card","task_id":linked_id}]
            assert body["catalog"]==[] and body["legacy_marks"]=={}
            return name,raw
        time.sleep(.3)
    raise AssertionError("No offline intake for the synthetic original note")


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
    # The visible Add control is independent of the soft-keyboard Done journey in Android instrumentation.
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
    # The old knowledge browser is gone, on fresh installs and upgrades alike.
    # Four live bottom destinations, no knowledge graph, cue editor or second review desk.
    nav=dump()
    assert all(find(nav,k,"content-desc") is not None for k in ("首页","备份","TXT","工具箱"))
    assert find(nav,["茧房","茧房星图","探索手记","旧线索与关联行动"]) is None
    enter("tools")
    assert find(dump(),["茧房","茧房星图","探索手记","旧线索与关联行动","茧房资料迁移"]) is None
    enter("home"); tap("设置","content-desc")
    tap("茧房资料迁移",scroll=True)
    assert find(dump(),["记第一条线索","记线索","线索清单","星图浏览"]) is None
    screenshot("02-migration-only")
    stop(); launch()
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

    # Exercise the default all-open feed, immediate state transitions and inverse operations.
    capture("quick fixture")
    tap("移到明天：quick fixture","content-desc",scroll=True)
    tap("撤销上次操作","content-desc")
    seek("移到明天：quick fixture","content-desc",scroll=True)
    tap("完成：quick fixture","content-desc",scroll=True)
    tap("撤销上次操作","content-desc")
    seek("回填待办结果：quick fixture","content-desc",scroll=True)
    assert next(t for t in state()["tasks"] if t["title"]=="quick fixture")["status"]=="OPEN"
    fixture(1); seek("回填待办结果：legacy open fixture","content-desc",scroll=True)
    tap("行动历史 · 1",scroll=True); seek("legacy done fixture",prefix=True,scroll=True)
    seek("没有记录时间",contains=True,scroll=True)
    fixture(1500); capture("04 after cap"); result("04 after cap","已完成")
    snapshot = state()
    assert len(snapshot["tasks"])==1501 and len(snapshot["pending"])==1501
    assert snapshot["pending"][-1]["task"]["title"]=="04 after cap"
    stop(); launch(); seek("快速添加待办标题","content-desc")
    assert len(state()["pending"])==1501
    # The removed legacy page cannot be used to create facts or to edit raw notes.
    # Independently upgrade an existing linked action and verify its original ID and
    # mixed-script source survive a normal result round-trip. The previous 1501 rows
    # were already verified above; only this disposable QA package is reset here.
    adb("shell","pm","clear",PKG)
    adb("shell","run-as",PKG,"mkdir","-p","shared_prefs")
    digest=hashlib.md5(b"mytodo:cocoon:v1:synthetic-card").digest()
    prior_id=str(uuid.UUID(bytes=digest,version=3))
    legacy={"id":prior_id,"title":"05 linked task","status":"OPEN","note":"",
            "createdAt":None,"updatedAt":None,"resolvedAt":None,"cocoonSource":"synthetic-card"}
    write_pref(PREFS,"todo_local_tasks_v1",{"schema":2,"tasks":[legacy],"pending":[]})
    original=[{"id":"synthetic-card","title":"學習用戶原話 / 简体","kind":"TRIAL","detail":"留存：測試＆原文"}]
    event={"id":"40000000-0000-4000-8000-000000000009","card":"synthetic-card","value":"UNSURE","time_ms":12345}
    local_reactions={"local":{"schema":1,"events":[event]},
                     "confirmed":{"schema":1,"events":[]},"seen":False}
    write_pref("shared_prefs/horizon_notes.xml","notes",original,
               extra={"reaction_state_v1":local_reactions})
    launch()
    first_package=staged_evidence(original,event,prior_id)
    result("05 linked task","已完成")
    stop(); launch()
    snapshot=state()
    assert len(snapshot["tasks"])==1 and len(snapshot["pending"])==1
    row=snapshot["tasks"][0]
    assert row["id"]==prior_id and row.get("cocoonSource")=="synthetic-card" and row["status"]=="DONE"
    assert first_package==staged_evidence(original,event,prior_id), "Restart or action result rewrote unchanged source material"
    prefs=ET.fromstring(adb("exec-out","run-as",PKG,"cat","shared_prefs/horizon_notes.xml"))
    assert json.loads(prefs.find("./string[@name='notes']").text)==original, "Private original text was transformed"
    assert json.loads(prefs.find("./string[@name='reaction_state_v1']").text)==local_reactions

    # Shell is not a trusted Think caller. A simple intent must never bypass confirmation,
    # disclose the matching action, or alter the task/outbox. This is a negative test only.
    adb("shell","am","start","-W","-n",PKG+"/com.z2846852.mysoul.LinkedActionActivity",
        "-a","com.z2846852.mytodo.CREATE_LINKED_ACTION","--es","source_kind","node",
        "--es","source_id","untrusted-fixture","--es","action_title","untrusted-fixture")
    time.sleep(.5)
    assert state()==snapshot and find(dump(),["新建 My Todo 行动","untrusted-fixture"]) is None
    # To test a rejection, verify the authority is installed first. A missing
    # provider / crashed app must not be reported as a successful privacy check.
    authority=PKG+".cocoon.intake"
    registration=adb("shell","dumpsys","package",PKG).decode()
    assert authority in registration, "The installed QA APK does not register the transfer authority"
    denied=subprocess.run(["adb","-s",SERIAL,"shell","content","query","--uri",
                           "content://"+authority+"/v1/snapshots"],capture_output=True,timeout=30)
    reply=(denied.stdout+denied.stderr).decode(errors="replace")
    assert "SecurityException" in reply or "Permission Denial" in reply, "Untrusted caller was not explicitly refused: "+reply[:300]
    assert first_package[0][:64] not in reply and "payload_json" not in reply
    print("PASS: offline capture, closed-with-note, history, no fictitious time, 1501 durable "
          "results, four-tab actions-only navigation, original linked ID and mixed-script raw retained, stable verified evidence digest across restart, unauthorized Think caller rejected")


if __name__=="__main__":
    verify_device()
    try:
        actions()
    except Exception:
        fail_artifact("actions-failure")
        raise