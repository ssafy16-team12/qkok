"""QA-125 격리된 워커 시험 전용. 결과에는 합성 입력 번호와 시간만 보관한다."""
import json
from pathlib import Path
import subprocess
import sys
import time

import redis

from prepare import ROOT, STREAM

DATA = "04e15ef9164fcd34b0550cf41186a65c12b0c79a"
# 채팅 수, 질문 수, 주입 간격(초), 한 번에 접수할 수
LOADS = {"smoke": (100, 20, .003, 10), "normal": (300, 60, .3, 1), "burst": (10000, 100, .0003, 20)}


def source(commit, path):
    return subprocess.check_output(["git", "show", f"{commit}:{path}"], cwd=ROOT, text=True)


def sql(pg, statement):
    return subprocess.check_output(["docker", "exec", "-i", pg, "psql", "-XAtq", "-v", "ON_ERROR_STOP=1",
                                    "-U", "platform", "-d", "qa125"], input=statement, text=True).strip()


def setup(pg):
    if sql(pg, "SHOW track_commit_timestamp;") != "on":
        raise RuntimeError("Commit timestamps required")
    if sql(pg, "SELECT to_regclass('public.qa_stamps') IS NOT NULL;") == "t":
        return
    sql(pg, """
        INSERT INTO users(provider,provider_subject,nickname)
          SELECT 'google',i::text,'사용자'||i FROM generate_series(1,10002) i;
        CREATE TABLE qa_stamps (qid bigint, step text, UNIQUE(qid,step));
        CREATE FUNCTION qa_observe() RETURNS trigger LANGUAGE plpgsql AS $$
        BEGIN
          IF TG_OP='INSERT' THEN INSERT INTO qa_stamps VALUES(NEW.id,'registered');
          ELSIF OLD.group_id IS NULL AND NEW.group_id IS NOT NULL THEN
            INSERT INTO qa_stamps VALUES(NEW.id,'grouped');
          ELSIF OLD.embedding IS NULL AND NEW.embedding IS NOT NULL THEN
            INSERT INTO qa_stamps VALUES(NEW.id,'embedded');
          END IF;
          RETURN NEW;
        END; $$;
        CREATE TRIGGER qa_commit AFTER INSERT OR UPDATE OF embedding,group_id ON questions
          FOR EACH ROW EXECUTE FUNCTION qa_observe();
    """)


def create_rooms(pg, runtime=False):
    field, value = ("", "") if runtime else (",embedding_profile", ",'qa125-te3l-1536'")
    rooms = sql(pg, f"""
        INSERT INTO chat_rooms(host_id,title,join_code,status,started_at{field})
          SELECT 1,'시험'||i, 'q'||i||'r'||txid_current(),'LIVE',now(){value}
          FROM generate_series(1,2) i RETURNING id;
    """)
    ids = sorted(map(int, rooms.splitlines()))
    for i, room in enumerate(ids):
        sql(pg, f"""INSERT INTO chat_room_participants
            SELECT {room},id,now() FROM users WHERE id=1 OR (id BETWEEN 2 AND 10001 AND (id-2)%2={i});""")
    return ids


def inject(client, rooms, preset, mixed, runtime=False):
    total, expected, interval, chunk = LOADS[preset]
    topics = json.loads(source(DATA, "scripts/question-evaluation/topics.json"))
    texts = [t.rstrip("?") + "?" for topic in topics for t in topic["chats"][:6]]
    lua = "backend/src/main/resources/lua/accept_chat.lua"
    sha = client.script_load((ROOT / lua).read_text() if runtime else source(STREAM, lua))
    messages = []
    step = total // expected
    for i in range(total):
        prefix = "room:{%d}:" % rooms[i % 2]
        seq = i // 2 + 1
        index = ((seq - 1) // step) * 2 + i % 2
        text = "ㅋㅋㅋ"
        is_question = (seq - 1) % step == (step - 1) // 2
        if is_question:
            text = texts[index]
            if mixed and index % 5 == 0:
                text = text.rstrip("?") + " 설명 부탁드려요"
        args = (sha, 3, prefix + "seq", prefix + "chat", prefix + "ended", i + 2, "손님", text, str(seq))
        messages.append((args, seq, index if is_question else None))
    accepted = {}
    times = []
    start = time.monotonic()
    for i in range(0, total, chunk):
        batch = messages[i:i + chunk]
        pipe = client.pipeline(transaction=False)
        for args, _, _ in batch:
            pipe.evalsha(*args)
        time.sleep(max(0, start + i * interval - time.monotonic()))
        answers = pipe.execute()
        for (_, seq, index), (status, assigned, stamp) in zip(batch, answers, strict=True):
            if status != "OK" or int(assigned) != seq:
                raise RuntimeError("Unexpected admission")
            times.append(int(stamp))
            if index is not None:
                accepted[index] = (seq, int(stamp))
    return accepted, (max(times) - min(times)) / 1e6


def collect(pg, rooms, accepted):
    first, last = rooms
    where = f"BETWEEN {first} AND {last}"
    for _ in range(180):
        state = sql(pg, f"""SELECT count(*) FROM questions WHERE chat_room_id {where}
            AND stage IN ('GROUPED','UNVERIFIED','REJECTED','FAILED');""")
        if int(state) >= len(accepted):
            break
        time.sleep(.25)
    counts = sql(pg, f"""SELECT count(*),count(DISTINCT(chat_room_id,chat_seq)) FROM chat_messages WHERE chat_room_id {where};""")
    lines = sql(pg, f"""
        WITH stamps AS (
            SELECT qid, step, (extract(epoch FROM pg_xact_commit_timestamp(xmin))*1000000)::bigint AS us
            FROM qa_stamps
        )
        SELECT q.chat_room_id,m.chat_seq,(extract(epoch FROM m.received_at)*1000000)::bigint,
            (extract(epoch FROM pg_xact_commit_timestamp(m.xmin))*1000000)::bigint,
            a.us, e.us, g.us, q.group_id, q.stage, q.source, b.chat_room_id, q.id
        FROM questions q JOIN chat_messages m ON m.id=q.chat_message_id
        JOIN stamps a ON a.qid=q.id AND a.step='registered'
        LEFT JOIN stamps e ON e.qid=q.id AND e.step='embedded'
        LEFT JOIN stamps g ON g.qid=q.id AND g.step='grouped'
        LEFT JOIN question_groups b ON b.id=q.group_id
        WHERE m.chat_room_id {where} ORDER BY q.id;
    """)
    expected = {(rooms[i % 2], seq): (i, stamp) for i, (seq, stamp) in accepted.items()}
    rows = []
    for line in lines.splitlines():
        room, seq, received, saved, registered, embedded, grouped, group, stage, source_name, owner, qid = line.split("|")
        i, stamp = expected[(int(room), int(seq))]
        if stamp != int(received) or (group and owner != room):
            raise RuntimeError("Timestamp or room mismatch")
        row = dict(index=i, stage=stage, source=source_name, group=int(group) if group else None, id=int(qid))
        for key, value in zip(("saved", "registered", "embedded", "grouped"), (saved, registered, embedded, grouped)):
            row[key] = (int(value) - stamp) / 1000000 if value else None
        rows.append(row)
    if len({row["index"] for row in rows}) != len(rows):
        raise RuntimeError("Duplicate registration")
    return counts, rows


def run(output, preset, name, mixed=True):
    if preset not in LOADS or not name.isalnum():
        raise ValueError("Invalid scenario")
    target = output / (name + ".json")
    if target.exists():
        raise FileExistsError(target)
    pg, cache = (output / "containers").read_text().splitlines()
    port = subprocess.check_output(["docker", "port", cache, "6379"], text=True).strip().split(":")[-1]
    password = subprocess.check_output(["docker", "exec", cache, "printenv", "REDIS_PASSWORD"], text=True).strip()
    client = redis.Redis(host="127.0.0.1", port=int(port), password=password, decode_responses=True)
    setup(pg)
    runtime = (output / "runtime").exists()
    rooms = create_rooms(pg, runtime)
    log = output / "worker.log"
    offset = log.stat().st_size
    accepted, duration = inject(client, rooms, preset, mixed, runtime)
    print(name, "received", len(accepted), duration, flush=True)
    counts, rows = collect(pg, rooms, accepted)
    pending = [client.xpending("room:{%d}:chat" % r, "classifier")["pending"] for r in rooms]
    sql(pg, f"UPDATE chat_rooms SET status='ENDED', ended_at=now() WHERE id IN ({rooms[0]},{rooms[1]});")
    events = [s for s in log.read_bytes()[offset:].decode(errors="replace").splitlines() if s.startswith("QA_")]
    result = dict(runtime=runtime, preset=preset, mixed=mixed, duration=duration, expected=len(accepted), counts=counts,
                  pending=pending, rows=rows, events=events)
    target.write_text(json.dumps(result))
    print(name, counts, len(rows), sum(row["grouped"] is not None for row in rows), pending, flush=True)


if __name__ == "__main__":
    run(Path(sys.argv[1]), sys.argv[2], sys.argv[3], "--rules-only" not in sys.argv)
