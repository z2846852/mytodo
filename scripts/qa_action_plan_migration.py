#!/usr/bin/env python3
"""Exact v1 fixture and v3 migration oracle. No real files/phones; UI QA may seed ONLY an isolated emulator."""
import argparse, json, re, sqlite3, subprocess, tempfile
from pathlib import Path
from uuid import UUID

PKG = 'com.z2846852.mytodo.qa'
DB = 'databases/todo-actions.db'
ROWS = 1503
DST = Path(__file__).resolve().parents[1]/'app/src/main/java/com/z2846852/mysoul/TodoTaskDatabase.kt'

def fixture(db):
    db.executescript("""
    CREATE TABLE tasks(seq INTEGER PRIMARY KEY AUTOINCREMENT,id TEXT NOT NULL UNIQUE,status TEXT NOT NULL,changed INTEGER NOT NULL,payload TEXT NOT NULL);
    CREATE INDEX task_status_order ON tasks(status,changed DESC,seq DESC);
    CREATE TABLE events(seq INTEGER PRIMARY KEY AUTOINCREMENT,eid TEXT NOT NULL UNIQUE,task_id TEXT NOT NULL,payload TEXT NOT NULL,sent INTEGER NOT NULL);
    CREATE INDEX outbox_order ON events(sent,seq); CREATE INDEX outbox_task ON events(task_id,sent);
    PRAGMA user_version=1;
    """)
    for n in range(1, ROWS+1):
        key=str(UUID(int=n)); status='OPEN' if n==1 else ('CLOSED' if n%2 else 'DONE')
        obj=dict(id=key,status=status,title=f'Synthetic {n}',note="contains % and _" if n==ROWS else '',createdAt=None,updatedAt=None,resolvedAt=None)
        raw=json.dumps(obj,ensure_ascii=False,separators=(',',':'))
        db.execute('INSERT INTO tasks(id,status,changed,payload) VALUES(?,?,?,?)',(key,status,0,raw))
        if n!=1:
            db.execute('INSERT INTO events(eid,task_id,payload,sent) VALUES(?,?,?,?)',(str(UUID(int=2000+n)),key,raw,1 if n%7==0 else 0))
    db.commit()

def before(db):
    return (db.execute('SELECT seq,id,status,changed,payload FROM tasks ORDER BY seq').fetchall(),
            db.execute('SELECT seq,eid,task_id,payload,sent FROM events ORDER BY seq').fetchall())

def verify(db,original):
    assert db.execute('PRAGMA user_version').fetchone()[0]==3
    assert db.execute('SELECT count(*) FROM task_sync_base').fetchone()[0]==0
    assert before(db)==original, 'Payloads, stable IDs, sequence, queue acknowledgements changed'
    assert db.execute('SELECT COUNT(*) FROM tasks WHERE plan_day IS NULL').fetchone()[0]==ROWS
    assert db.execute("SELECT title_text FROM tasks WHERE instr(lower(note_text),lower(?))>0",('% and _',)).fetchall()==[(f'Synthetic {ROWS}',)]
    assert db.execute("SELECT count(*) FROM tasks WHERE title_text != ''").fetchone()[0]==ROWS

def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('--serial',help='Dedicated isolated Android emulator serial, e.g. emulator-5554')
    p.add_argument('--allow-reset-qa',action='store_true',help='Reset only com.z2846852.mytodo.qa on the specified emulator')
    args=p.parse_args()
    with tempfile.TemporaryDirectory() as t:
        file=Path(t)/'v1.db'; db=sqlite3.connect(file); fixture(db); original=before(db)
        if not args.serial:
            # Execute the shipping migration DDL against an actual SQLite database; emulate Kotlin JSON backfill.
            body=DST.read_text(encoding='utf-8').split('override fun onUpgrade',1)[1].split('private val helper=',1)[0]
            ddl=re.findall(r'db\.execSQL\("([^"]+)"\)',body)
            assert len(ddl)==5
            for sql in ddl: db.execute(sql)
            for seq,_,_,_,payload in original[0]:
                row=json.loads(payload); db.execute('UPDATE tasks SET title_text=?,note_text=? WHERE seq=?',(row['title'],row['note'],seq))
            db.execute('PRAGMA user_version=3'); verify(db,original); db.close()
            print(f'Host SQLite v1 to v3 DDL, {ROWS} unchanged payloads, all receipts, literal note search verified.')
            return
        assert args.allow_reset_qa and re.fullmatch(r'emulator-\d+',args.serial), 'Test supports disposable emulators only, with explicit --allow-reset-qa'
        def adb(*cmd, data=None):
            return subprocess.run(['adb','-s',args.serial,*cmd],check=True,input=data,capture_output=True,timeout=50).stdout
        assert adb('shell','getprop','ro.kernel.qemu').strip()==b'1'
        assert adb('shell','pm','path',PKG).strip(), 'Install My Todo QA first'
        db.close(); adb('shell','pm','clear',PKG); adb('shell','run-as',PKG,'mkdir','-p','databases')
        adb('exec-in','run-as',PKG,'sh','-c','cat > '+DB,data=file.read_bytes())
        adb('shell','am','start','-W','-n',PKG+'/com.z2846852.mysoul.MainActivity')
        adb('shell','uiautomator','dump','/sdcard/mytodo-plan-migration.xml')
        assert 'Synthetic 1' in adb('exec-out','cat','/sdcard/mytodo-plan-migration.xml').decode(), 'Migrated open action not rendered by Home'
        adb('shell','am','force-stop',PKG)
        verified=Path(t)/'verified.db'; verified.write_bytes(adb('exec-out','run-as',PKG,'cat',DB))
        if subprocess.run(['adb','-s',args.serial,'shell','run-as',PKG,'test','-s',DB+'-wal']).returncode==0:
            Path(str(verified)+'-wal').write_bytes(adb('exec-out','run-as',PKG,'cat',DB+'-wal'))
        db=sqlite3.connect(verified); verify(db,original); db.close()
        print(f'Native Home upgrade: {ROWS} payloads, existing local results and acknowledgement flags unchanged.')

if __name__ == '__main__':
    main()
