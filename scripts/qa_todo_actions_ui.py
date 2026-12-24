#!/usr/bin/env python3
"""Drive the actual QA-only Android app in an isolated emulator (synthetic data)."""
import json
import re
import subprocess
import sys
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
    p=ET.fromstring(adb("exec-out","run-as",PKG,"cat",PREFS))
    return json.loads(next(e.text for e in p if e.get("name")=="todo_local_tasks_v1"))

def legacy_fixture():
    adb("shell","am","force-stop",PKG)
    adb("shell","run-as",PKG,"mkdir","-p","shared_prefs")
    p=ET.Element("map")
    row=ET.SubElement(p,"string",{"name":"todo_local_tasks_v1"})
    row.text=json.dumps({"schema":1,"tasks":[
        {"id":"30000000-0000-4000-8000-000000000001","title":"legacy done fixture","done":True},
        {"id":"30000000-0000-4000-8000-000000000002","title":"legacy open fixture","done":False},
    ]})
    adb("exec-in","run-as",PKG,"sh","-c","cat > "+PREFS,input=ET.tostring(p,encoding="utf-8",xml_declaration=True))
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
    print("Native proof: demo-free Cocoon, one-line capture, explicit not-done with note, offline event, V1 completion retained without fictitious time")
except Exception:
    screenshot("failure")
    try:
        (out/"failure.xml").write_bytes(adb("exec-out","cat","/sdcard/mytodo-smoke.xml"))
    except Exception:
        pass
    raise
