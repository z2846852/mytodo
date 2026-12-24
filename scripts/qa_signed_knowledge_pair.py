#!/usr/bin/env python3
"""Official signed apps only; public synthetic sample on a new offline CI AVD.
No test APK, account, provider impersonation, private file read/write, or adb run-as.
"""
import subprocess
import time
from qa_todo_ui import adb, back, bounds, dump, fail_artifact, find, screenshot, seek, SERIAL, tap, tap_node

TODO="com.z2846852.mytodo"
THINK="com.z2846852.mysoul"
ACT="/com.z2846852.mysoul.MainActivity"
TITLE="06 native pair"
BODY="07 source evidence"
NOTE="08 exact prior action"


def foreground(pkg):
    adb("shell","am","start","-W","-n",pkg+ACT)
    # Both apps are tested without granting any incidental runtime permission.
    if (p:=find(dump(),["Don’t allow","Don’t Allow","Deny","不允许"])) is not None: tap_node(p)


def choose_trial():
    # The older chooser animates above a native dashboard. Only repeat if that exact
    # original chooser is still present; never press through into another activity.
    for attempt in range(6):
        nodes=dump()
        if find(nodes,"标题") is not None:
            return
        if find(nodes,"添加哪种记录？") is not None:
            row=find(nodes,"还没做过",prefix=True)
            if row is not None:
                tap_node(row)
        time.sleep(.85)
    seek("标题")


def enter_graph():
    foreground(THINK)
    for _ in range(10):
        nodes=dump()
        if find(nodes,"月度认知复盘待完成",contains=True) is not None:
            tap("稍后")
            continue
        if find(nodes,"已载入旧线索",contains=True) is not None: return
        if (nav:=find(nodes,"认知","content-desc",prefix=True)) is not None:
            tap_node(nav);break
        time.sleep(.3)
    else: raise AssertionError("Could not open the normal My Think cognition tab")
    tap("3D 知识图谱",contains=True,scroll=True)


def on_screen(n):
    x1,y1,x2,y2=bounds(n)
    return x2-x1>3 and y2-y1>3


def card_control(words,*,contains=False):
    # Chromium includes descendants clipped completely outside this scrolling
    # details card. A text match alone proves neither visibility nor usability.
    for _ in range(16):
        nodes=dump()
        hit=find([n for n in nodes if on_screen(n)],words,contains=contains)
        if hit is not None:
            return hit
        cards=[bounds(n) for n in nodes if n.get("package")==THINK and
               n.get("class")=="android.view.View" and n.get("scrollable")=="true" and
               on_screen(n) and bounds(n)[3]-bounds(n)[1]>130]
        if not cards: break
        x1,y1,x2,y2=max(cards,key=lambda b:b[3])
        middle=(x1+x2)//2
        # Deliberately avoid both the graph canvas and the horizontal native toolbar.
        adb("shell","input","swipe",middle,y2-20,middle,y1+25,500)
        time.sleep(.3)
    raise AssertionError(f"The graph detail card did not visibly expose {words!r}")


def choose_result():
    # Never tap the search input itself or the keyboard suggestion.
    for _ in range(12):
        nodes=dump()
        choices=[n for n in nodes if on_screen(n) and not (n.get("class") or "").endswith("EditText")
                 and n.get("package")==THINK and
                 any(TITLE in (n.get(k) or "") for k in ("text","content-desc"))]
        if choices:
            tap_node(choices[-1]);return
        time.sleep(.3)
    raise AssertionError("The actual imported knowledge title was not a selectable graph search result")


def run():
    assert adb("emu","avd","name").decode().splitlines()[0].strip()=="todo-release-pair", "Fresh release-pair AVD only"
    assert adb("shell","getprop","ro.kernel.qemu").strip()==b"1"
    packages=adb("shell","pm","list","packages").decode().splitlines()
    assert not any("package:"+p in packages for p in (TODO,THINK)), "Refusing to touch an existing app install"
    assert adb("shell","settings","get","global","airplane_mode_on").strip()==b"1"
    for key in ("window_animation_scale","transition_animation_scale","animator_duration_scale"):
        adb("shell","settings","put","global",key,"0")
    adb("shell","wm","size","720x1480"); adb("shell","wm","density","320")
    adb("shell","wm","dismiss-keyguard")
    adb("install","pair-apk/previous/MyTodo-release.apk")
    foreground(TODO)
    tap("茧房","content-desc");tap("新增本机记录","content-desc")
    choose_trial(); tap("标题");adb("shell","input","text",TITLE.replace(" ","%s"))
    tap("最小的一步",prefix=True,scroll=True);adb("shell","input","text",BODY.replace(" ","%s"))
    back();tap("保存")
    tap("查看全部记录","content-desc");tap(TITLE,contains=True)
    seek(BODY,contains=True,scroll=True)
    tap("把这条线索变成行动",scroll=True);tap("加入待办")
    tap("打开这条线索的行动",scroll=True)
    tap("备注（选填）",scroll=True);adb("shell","input","text",NOTE.replace(" ","%s"));back()
    tap("保存",scroll=True);seek("打开这条线索的行动",scroll=True)
    screenshot("01-created-in-old-signed-todo")
    # Android itself refuses the upgrade if production signatures don't match.
    adb("install","-r","pair-apk/todo/MyTodo-release.apk");foreground(TODO)
    assert find(dump(),["茧房","探索手记"]) is None
    tap("设置","content-desc");tap("茧房资料迁移",scroll=True)
    # Opening the status page is neither login nor a remote upload.
    seek("笔记 1 条",contains=True,scroll=True)
    screenshot("02-offline-transfer-staged")
    denied=subprocess.run(["adb","-s",SERIAL,"shell","content","query","--uri",
                           "content://"+TODO+".cocoon.intake/v1/snapshots"],capture_output=True,timeout=25)
    output=(denied.stdout+denied.stderr).decode(errors="replace")
    assert "SecurityException" in output or "Permission Denial" in output
    assert TITLE not in output and BODY not in output
    adb("install","pair-apk/think/MyThink-release.apk")
    enter_graph()
    seek("已载入旧线索 1 条",contains=True,scroll=True)
    screenshot("03-offline-receipt-in-real-think")
    # Verify the actual title and source, not merely a total loaded count.
    tap("搜索",scroll=True)
    seek("查找知识与出处",contains=True,scroll=True)
    inputs=[n for n in dump() if (n.get("class") or "").endswith("EditText")]
    if inputs: tap_node(inputs[0])  # The graph also automatically focuses this input.
    adb("shell","input","text",TITLE.replace(" ","%s"))
    choose_result()
    card_control(BODY,contains=True);screenshot("04-original-source-in-graph")
    # The handoff of an original is not a re-created task. A marker known only
    # to the older task must be present in the existing action's editor.
    tap_node(card_control("建立或查看行动"))
    seek("回填结果",scroll=True);seek(NOTE,scroll=True)
    assert find(dump(),"新建 My Todo 行动") is None
    screenshot("05-existing-action-reopened");tap("取消")

    # The second offline import from the same unmodified source must keep one record.
    adb("shell","am","force-stop",THINK)
    enter_graph()
    seek("已载入旧线索 1 条",contains=True,scroll=True)
    assert find(dump(),"已载入旧线索 2 条",contains=True) is None
    screenshot("06-second-open-still-one-source")

    print("PASS: synthetic original entered in official old Todo, normal signed upgrade, shell denied, offline original found in official Think graph, and that node reopened the old action with the pre-upgrade marker; no private files or GitHub credentials.")

if __name__=="__main__":
    try: run()
    except Exception:
        fail_artifact("pair-failure")
        raise
