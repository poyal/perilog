#!/usr/bin/env python3
"""Exercise saved Android tasks and DocumentsUI with synthetic data in the debug application."""
import argparse
from contextlib import closing
import datetime
import json
import os
from pathlib import Path
import re
import sqlite3
import tempfile
import time
import uuid

from compatibility_ui import Device

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "com.poyal.perilog.debug"


def stopped_task(device):
    report = device.adb("shell", "dumpsys", "activity", "activities")
    blocks = [b for b in re.split(r"\n\s*\* Hist\s+#\d+:", report)[1:] if PACKAGE + "/" in b.splitlines()[0]]
    return bool(blocks) and all(re.search(r"\b(?:mState|state)=STOPPED\b", b) and "mHaveState=true" in b for b in blocks)


def kill_saved_process(device):
    pid = device.adb("shell", "pidof", PACKAGE)
    assert re.fullmatch(r"\d+", pid)
    device.adb("shell", "input", "keyevent", "KEYCODE_HOME")
    for _ in range(60):
        if stopped_task(device):
            break
        time.sleep(.25)
    else:
        raise AssertionError("Android did not save the background task")
    assert device.adb("shell", "pidof", PACKAGE) == pid
    device.adb("shell", "run-as", PACKAGE, "kill", "-9", pid)
    device.start()
    after = device.adb("shell", "pidof", PACKAGE)
    assert re.fullmatch(r"\d+", after) and after != pid
    return [int(pid), int(after)]


def database(device):
    # Only call after a workflow is complete. Force-stop leaves a consistent DB/WAL pair.
    device.adb("shell", "am", "force-stop", PACKAGE)
    with tempfile.TemporaryDirectory() as directory:
        names = device.adb("shell", "run-as", PACKAGE, "ls", "databases").splitlines()
        for name in ("perilog.db", "perilog.db-wal"):
            if name in names:
                (Path(directory) / name).write_bytes(device.adb("exec-out", "run-as", PACKAGE, "cat", "databases/" + name, binary=True))
        with closing(sqlite3.connect(Path(directory) / "perilog.db")) as connection:
            connection.row_factory = sqlite3.Row
            tables = [r[0] for r in connection.execute("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%'")]
            assert connection.execute("PRAGMA integrity_check").fetchone()[0] == "ok"
            return {table: [dict(row) for row in connection.execute('SELECT * FROM "' + table.replace('"','""') + '" ORDER BY rowid')] for table in tables}


def reveal_above(device, text):
    for _ in range(16):
        root = device.tree()
        if device.find(text=text, root=root):
            return
        areas = [list(map(int,re.findall(r"\d+", n.get("bounds",""))))
                 for n in root.iter("node") if n.get("scrollable") == "true"]
        if areas:
            x1, y1, x2, y2 = max(areas, key=lambda b:(b[3]-b[1])*(b[2]-b[0]))
            start, end = y1+(y2-y1)//5, y2-(y2-y1)//5
            device.adb("shell","input","swipe",str((x1+x2)//2),str(start),str((x1+x2)//2),str(end),"260")
    raise AssertionError("Control not reached: " + text)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--avd", required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=False)
    sdk = Path(os.environ.get("ANDROID_HOME", ROOT / ".tools/android-sdk"))
    device = Device(sdk / "platform-tools/adb", args.serial, args.avd, args.output, PACKAGE)
    assert device.api >= 31
    day = datetime.date.fromisoformat(device.adb("shell","date","+%Y-%m-%d"))
    stamp = uuid.uuid4().hex[:10]
    filename = "perilog-" + stamp + ".json"
    remote = "/sdcard/Download/" + filename
    product = {"id":"fixture-fluid","name":"Sample fluid"}
    items = [{"productId":product["id"], "name":product["name"], "quantity":2}]
    records = [{"id":name, "date":date.isoformat(), "saved":True, "usageConfirmed":True, "items":items,
                "createdAt":index, "updatedAt":index} for index,(name,date) in enumerate(
                    [("previous-day", day-datetime.timedelta(days=1)), ("today-input", day)], 1)]
    fixture = {"products":[product], "treatments":records,
               "usages":[{k:r[k] for k in ("id","date","createdAt","items")} | {"kind":"MACHINE"} for r in records],
               "receipts":[{"id":"delivery","date":records[0]["date"],"createdAt":0,
                            "lines":[{"id":"lot","productId":product["id"],"quantity":20}]}]}
    local = args.output / filename
    local.write_text(json.dumps(fixture), encoding="utf-8")
    checks = {}
    result = {"status":"RUNNING", "checks":checks, "font":device.adb("shell","settings","get","system","font_scale")}
    rotation = device.adb("shell","wm","user-rotation").split()
    assert rotation in (["free"], ["lock","0"], ["lock","1"], ["lock","2"], ["lock","3"])

    def rotate(value):
        device.adb("shell","wm","user-rotation","lock",str(value))
        for _ in range(30):
            if re.search(r"\bmRotation=" + str(value) + r"\b", device.adb("shell","dumpsys","window","displays")):
                return
            time.sleep(.25)
        raise AssertionError(f"Display did not reach rotation {value}")

    def select():
        device.settings()
        device.tap("데이터 내보내기·가져오기", scroll=True)
        device.tap("백업 파일 가져오기", scroll=True)
        if not device.find(text=filename):
            device.tap(desc="Show roots")
            device.tap("Downloads")
        device.tap(filename, scroll=True)
        device.wait_text("백업으로 전체 복원할까요?")

    try:
        device.adb("push",str(local),remote)
        device.adb("shell","input","keyevent","KEYCODE_WAKEUP")
        device.adb("shell","wm","dismiss-keyguard")
        device.adb("shell","pm","grant",PACKAGE,"android.permission.POST_NOTIFICATIONS")
        device.restart()
        device.wait_text("홈")
        base = database(device)
        select()
        rotate(1)
        device.wait_text("백업으로 전체 복원할까요?")
        rotate(0)
        device.wait_text("백업으로 전체 복원할까요?")
        checks["restoreDialogPid"] = kill_saved_process(device)
        device.wait_text("백업으로 전체 복원할까요?")
        device.tap("취소")
        assert database(device) == base
        checks["cancelPreservedAllTables"] = True
        select()
        device.adb("shell","rm",remote)
        checks["missingDocumentPid"] = kill_saved_process(device)
        device.wait_text("백업 파일 가져오기")
        assert not device.find(text="백업으로 전체 복원할까요?")
        assert database(device) == base
        checks["lostDocumentPreservedAllTables"] = True
        device.adb("push",str(local),remote)
        select()
        device.tap("확인")
        device.wait_text("데이터를 복원했어요")
        before = database(device)
        assert {r["id"] for r in before["treatments"]} == {"previous-day","today-input"}
        device.start()
        device.tap("이어서 입력하기", scroll=True)
        device.tap("이번 기록만 수량 조정", scroll=True)
        device.tap(desc="Sample fluid 수량", scroll=True)
        device.adb("shell","input","keyevent","KEYCODE_MOVE_END","KEYCODE_DEL")
        device.adb("shell","input","text","3")
        if "mInputShown=true" in device.adb("shell","dumpsys","input_method"):
            device.back()
        reveal_above(device, "어제")
        device.tap("어제")
        device.wait_text("저장하고 이동")
        checks["quantityDialogPid"] = kill_saved_process(device)
        device.tap("계속 입력")
        # Save without re-entering the quantity. The reopened DB below must contain that exact edit.
        reveal_above(device, "어제")
        device.tap("어제")
        device.tap("저장하고 이동")
        previous_day = day - datetime.timedelta(days=1)
        weekday = "월화수목금토일"[previous_day.weekday()]
        device.wait_text(f"{previous_day:%Y. %m. %d} ({weekday})")
        after = database(device)
        for table in ("treatments","usages"):
            rows = {r["id"]:r for r in after[table]}
            assert len(after[table]) == len(rows) == 2
            assert rows["previous-day"] == next(r for r in before[table] if r["id"] == "previous-day")
            assert rows["today-input"]["date"] == day.isoformat()
            assert json.loads(rows["today-input"]["items"])[0]["quantity"] == 3
        assert before["receipts"] == after["receipts"] and after["drafts"] == []
        assert all(not r["cancelled"] for r in after["usages"])
        assert sum(json.loads(r["items"])[0]["quantity"] for r in after["usages"]) == 5
        checks["quantityDateStockPreserved"] = True
        result["status"] = "PASS"
    except Exception as error:
        result.update(status="FAIL", error=str(error))
        device.capture("failure")
        raise
    finally:
        device.adb("shell","rm","-f",remote)
        device.adb("shell","wm","user-rotation",*rotation)
        (args.output / "result.json").write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")


if __name__ == "__main__":
    main()
