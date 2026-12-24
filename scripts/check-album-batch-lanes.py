"""SQLite regression against the production v1 schema and lane queries; fixture data only."""
import re
import sqlite3
from pathlib import Path

src = Path("app/src/main/java/com/z2846852/mysoul")
store = (src / "AlbumIngestStore.kt").read_text(encoding="utf-8")
trial = re.search(r'const val SCOPE = "([^"]+)"', (src / "AlbumIngestTrial.kt").read_text(encoding="utf-8"))[1]
local = sqlite3.connect(":memory:")
for ddl in re.findall(r'db.execSQL\("""(CREATE TABLE.*?)"""\)', store, re.S):
    local.execute(ddl)
match_trial, match_full = re.search(r'val lane = if \(trial.isNotEmpty\(\)\) "([^"]+)" else "([^"]+)"', store).groups()
lane_query = re.search(r'rawQuery\("(SELECT id,state FROM batch WHERE \$lane LIMIT 1)"', store)[1]
snapshot = re.search(r'rawQuery\("""(SELECT b.id,b.peer,b.scope.*?GROUP BY b.id LIMIT 1)"""', store, re.S)[1]
def state(q, arg):
    return local.execute(snapshot.replace("$match", q), (arg,)).fetchone()

def add_batch(batch, scope, status):
    local.execute("INSERT INTO batch(id,peer,scope,scanned,state) VALUES(?, 'paired-test',?,1,?)",
                  (batch, scope, status))

def add_image(batch, item, offset):
    local.execute("INSERT INTO item (id,batch,uri,name,source,image,modified,state,reason,offset) "
                  "VALUES (?,?,'content://synthetic/fixture','sample.png','fixture/sample.png',1,0,'pending','',?)",
                  (item, batch, offset))

add_batch("prior-full", "3", "paused")
add_image("prior-full", "old-file", 16983)
assert local.execute(lane_query.replace("$lane", match_full), (trial,)).fetchone() == ("prior-full", "paused")
assert local.execute(lane_query.replace("$lane", match_trial), (trial,)).fetchone() is None
previous = state("b.scope<>?", trial)
old = local.execute("SELECT * FROM item WHERE batch='prior-full'").fetchall()

# Creating a trial consults only its lane, so the existing paused whole-library checkpoint cannot be replaced.
with local:
    assert local.execute(lane_query.replace("$lane", match_trial), (trial,)).fetchone() is None
    add_batch("picked-test", trial, "queued")
    for idx in range(5):
        add_image("picked-test", f"picked-{idx}", 0)
assert state("b.scope<>?", trial) == previous
assert state("b.id=?", "prior-full")[4:8] == ("paused", "", "", 1)
picked = state("b.scope=?", trial)
assert picked[0] == "picked-test" and picked[3] == 1 and picked[4] == "queued" and picked[7] == 5 and picked[13] == 5

# Trial progress/report or its explicit discard never writes the old full batch.
with local:
    local.execute("UPDATE item SET state='uploaded' WHERE batch='picked-test'")
    local.execute("UPDATE batch SET state='finished' WHERE id='picked-test'")
assert state("b.id=?", "picked-test")[8] == 5
assert state("b.id=?", "prior-full") == previous
assert local.execute("SELECT * FROM item WHERE batch='prior-full'").fetchall() == old
with local:
    count = local.execute("DELETE FROM batch WHERE id=? AND scope=?", ("prior-full", trial)).rowcount
    assert count == 0
    assert local.execute("DELETE FROM batch WHERE id=? AND scope=?", ("picked-test", trial)).rowcount == 1
    local.execute("DELETE FROM item WHERE batch=?", ("picked-test",))
assert state("b.scope<>?", trial) == previous and state("b.scope=?", trial) is None
assert local.execute("SELECT * FROM item WHERE batch='prior-full'").fetchall() == old
print("PASS: existing schema, paused full batch and 16983-byte checkpoint unchanged by a 5-photo trial")

# A deliberately paused batch is durable before the OS cancellation. A restarted
# owner sees it as inactive, and a stale runner cannot overwrite it.
activity = (src / "AlbumIngestActivity.kt").read_text(encoding="utf-8")
pause = activity.split('"pause" -> checkNotNull(existing).id.also {', 1)[1].split('"retry"', 1)[0]
assert pause.index('store.state(it, "paused")') < pause.index('IngestRuntime.stop(this)')
paused_guard = re.search(r'else "(id=\? AND state!=.paused.)"', store)[1]
assert local.execute(f"UPDATE batch SET state='running' WHERE {paused_guard}", ("prior-full",)).rowcount == 0
assert state("b.id=?", "prior-full")[4] == "paused"
assert '"paused"' not in re.search(r'val live get\(\) = state in listOf\((.*?)\)', store)[1]
print("PASS: explicit pause persists before OS cancellation and cannot be overwritten by a stale runner")

# Held videos are not in queue totals or thumbnail pages; the exact resume checkpoint survives
# deselection, re-selection and coexistence with a completed video and ordinary photo.
with local:
    local.execute("""INSERT INTO item(id,batch,uri,name,source,image,modified,state,reason,offset,bytes,sha,md5,folder_key)
        VALUES ('partial','prior-full','content://fixture/video/1','fixture.mp4','fixture',0,1,'pending','',
                1234,5678,'synthetic-sha','synthetic-md5','primary/Movies')""")
    local.execute("""INSERT INTO item(id,batch,uri,name,source,image,modified,state,reason,offset)
        VALUES ('done','prior-full','content://fixture/video/2','done.mp4','fixture',0,1,'uploaded','',10)""")
queue = re.search(r'rawQuery\("""(SELECT rowid,uri,image FROM item.*?LIMIT \? OFFSET \?)"""', store, re.S)[1]
preview = lambda: [q[1] for q in local.execute(queue, ('prior-full', 20, 0))]
checkpoint = lambda: local.execute("SELECT offset,bytes,sha,md5 FROM item WHERE id='partial'").fetchone()
assert state("b.id=?", "prior-full")[7] == 3 and "content://fixture/video/1" in preview()
assert checkpoint() == (1234,5678,'synthetic-sha','synthetic-md5')
with local:
    local.execute("UPDATE item SET state='video_held' WHERE id='partial' AND state='pending'")
assert state("b.id=?", "prior-full")[7:10] == (2,1,0) and state("b.id=?", "prior-full")[20] == 1
assert preview() == ['content://synthetic/fixture']
assert checkpoint() == (1234,5678,'synthetic-sha','synthetic-md5')
with local:
    local.execute("UPDATE item SET state='pending' WHERE id='partial' AND state='video_held'")
assert state("b.id=?", "prior-full")[7] == 3 and state("b.id=?", "prior-full")[20] == 0
assert "content://fixture/video/1" in preview() and checkpoint()[0] == 1234
worker = (src / "AlbumIngestWorker.kt").read_text(encoding="utf-8")
assert worker.index("store.applyVideoSelection(id, AlbumVideoFolders(c).read()") < worker.index("val page = db { store.pendingPage(")
assert "TodoManagementPair.ROLE" in worker
print("PASS: deselection holds partial videos, preserves offsets and completed/photo receipts, reselect restores queue")
