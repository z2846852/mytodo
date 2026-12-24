#!/usr/bin/env python3
"""Drive the actual QA-only Android app in an isolated emulator (synthetic data)."""
import json
import re
import subprocess
import sys
import sqlite3
import tempfile
import time
from pathlib import Path
from xml.etree import ElementTree as ET

PKG="com.z2846852.mytodo.qa"
PREFS="shared_prefs/soul.xml"
COMPONENT=PKG+"/com.z2846852.mysoul.MainActivity"
SERIAL="emulator-5554"
out=Path(sys.argv[1])
out.mkdir(parents=True,exist_ok=True)

def adb(*args, **kw):
    return subprocess.run(["adb","-s",SERIAL,*args],check=True,capture_output=True,timeout=25,**kw).stdout

def dump():
    adb("shell","uiautomator","dump","/sdcard/mytodo-smoke.xml")
    text=adb("exec-out","cat","/sdcard/mytodo-smoke.xml")
    return list(ET.fromstring(text).iter("node"))

def seek(value, attr="text", prefix=False):
    for _ in range(8):
        for n in dump():
            found=n.get(attr,"")
            if (prefix and found.startswith(value)) or found==value:
                return n
        time.sleep(.5)
    raise AssertionError("Missing UI control "+value)

def tap(value, attr="text", prefix=False):
    node=seek(value,attr,prefix)
    x1,y1,x2,y2=[int(x) for x in re.findall(r"\d+",node.get("bounds",""))]
    adb("shell","input","tap",str((x1+x2)//2),str((y1+y2)//2))
    time.sleep(.35)

def launch():
    adb("shell","am","start","-W","-n",COMPONENT)

def screenshot(name):
    try:
        (out/(name+".png")).write_bytes(adb("exec-out","screencap","-p"))
    except Exception:
        pass

def state():
    # Only the QA app on the pinned synthetic emulator. Include WAL when the OS uses it.
    with tempfile.TemporaryDirectory() as folder:
        path=Path(folder)/"todo.db"
        path.write_bytes(adb("exec-out","run-as",PKG,"cat","databases/todo-actions.db"))
        wal="databases/todo-actions.db-wal"
        if subprocess.run(["adb","-s",SERIAL,"shell","run-as",PKG,"test","-s",wal],capture_output=True).returncode==0:
            Path(str(path)+"-wal").write_bytes(adb("exec-out","run-as",PKG,"cat",wal))
        db=sqlite3.connect(str(path))
        try:
            return {"tasks":[json.loads(row[0]) for row in db.execute("SELECT payload FROM tasks ORDER BY seq DESC")],
                    "pending":[{"id":i,"task":json.loads(v)} for i,v in db.execute("SELECT eid,payload FROM events WHERE sent=0 ORDER BY seq")]}
        finally:
            db.close()

def write_pref(file,key,value):
    p=ET.Element("map")
    row=ET.SubElement(p,"string",{"name":key});row.text=json.dumps(value)
    adb("exec-in","run-as",PKG,"sh","-c","cat > "+file,input=ET.tostring(p,encoding="utf-8",xml_declaration=True))

def legacy_fixture(count=1):
    adb("shell","pm","clear",PKG)
    adb("shell","run-as",PKG,"mkdir","-p","shared_prefs")
    old=[{"id":f"30000000-0000-4000-8000-{i:012d}","title":"legacy done fixture "+str(i),"done":True} for i in range(1,count+1)]
    if count==1: old.append({"id":"60000000-0000-4000-8000-000000000001","title":"legacy open fixture","done":False})
    write_pref(PREFS,"todo_local_tasks_v1",{"schema":1,"tasks":old})
    write_pref("shared_prefs/horizon_notes.xml","notes",[{"id":"synthetic-card","title":"card fixture","kind":"TRIAL","detail":"sample"}])
    launch()

try:
    assert adb("shell","getprop","ro.kernel.qemu").strip()==b"1","Device is not an emulator"
    launch()
    seek("快速添加待办标题","content-desc")
    tap("茧房")
    seek("星图暂无笔记或事实卡。")
    assert not any("认知差集与纠正线索" in n.get("text","") for n in dump())
    assert not any("100 条事实" in n.get("text","") or "下拉" in n.get("text","") for n in dump())
    screenshot("cocoon-empty")
    tap("首页")
    tap("快速添加待办标题","content-desc")
    adb("shell","input","text","fixture%sfreezer")
    tap("添加待办","content-desc")
    seek("fixture freezer")
    assert not state()["pending"]
    tap("回填待办结果：fixture freezer","content-desc")
    tap("未完成（不做了）")
    tap("备注（选填）")
    adb("shell","input","text","not%senough%sroom")
    adb("shell","input","keyevent","4")
    tap("保存")
    seek("现在没有待办。")
    assert not any(n.get("text")=="fixture freezer" for n in dump())
    snapshot=state()
    row=snapshot["tasks"][0]
    assert row["status"]=="CLOSED" and row["note"]=="not enough room"
    assert snapshot["pending"][0]["task"]==row
    tap("行动历史 · 1")
    seek("fixture freezer",prefix=True)
    screenshot("archived-result")
    legacy_fixture()
    seek("legacy open fixture")
    tap("行动历史 · 1")
    item=seek("legacy done fixture",prefix=True)
    assert "没有记录时间" in item.get("text","")
    screenshot("legacy-history")
    legacy_fixture(1500)
    seek("现在没有待办。")
    tap("快速添加待办标题","content-desc")
    adb("shell","input","text","after%scap")
    tap("添加待办","content-desc")
    tap("回填待办结果：after cap","content-desc")
    tap("已完成");tap("保存")
    snapshot=state()
    assert len(snapshot["tasks"])==1501 and len(snapshot["pending"])==1501
    assert snapshot["pending"][-1]["task"]["title"]=="after cap"
    adb("shell","am","force-stop",PKG);launch()
    seek("现在没有待办。")
    assert len(state()["pending"])==1501
    tap("茧房");tap("查看全部记录","content-desc")
    tap("还没做过 · card fixture");tap("把这条线索变成行动");tap("加入待办")
    tap("打开这条线索的行动");tap("已完成");tap("保存")
    tap("打开这条线索的行动");seek("回填结果");tap("取消")
    snapshot=state()
    cards=[t for t in snapshot["tasks"] if t.get("cocoonSource")=="synthetic-card"]
    assert len(cards)==1 and cards[0]["status"]=="DONE"
    assert len(snapshot["pending"])==1502
    print("Native proof: 1,500 old completions + pending results retained; capture and completion #1,501 offline; process restart; opening a Cocoon action twice keeps one task and its result.")
    print("Native proof: demo-free Cocoon, one-line capture, explicit not-done with note, offline event, V1 completion retained without fictitious time")
except Exception:
    screenshot("failure")
    try:
        (out/"failure.xml").write_bytes(adb("exec-out","cat","/sdcard/mytodo-smoke.xml"))
    except Exception:
        pass
    raise
