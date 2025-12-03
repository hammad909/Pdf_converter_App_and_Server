import os
import shutil
import asyncio
import random
import string
import uuid
from typing import List
from fastapi import FastAPI, UploadFile, File, HTTPException
from fastapi.responses import FileResponse
from fastapi.middleware.cors import CORSMiddleware
import socketio

UPLOAD_DIR = "uploads"
os.makedirs(UPLOAD_DIR, exist_ok=True)

app = FastAPI()

# Socket.IO async server
sio = socketio.AsyncServer(async_mode="asgi", cors_allowed_origins="*")
socket_app = socketio.ASGIApp(sio, app)

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)

# --- server state ---
# connected: sid -> {"code": code, "client_id": client_id, "role": role}
connected = {}

# clients_in_room: code -> { client_id: sid_or_None }
clients_in_room = {}

# set of valid codes
valid_codes = set()

# reconnect timers: code -> asyncio.Task
reconnect_timers = {}

# configurable timeout (seconds) to wait for peer reconnection
RECONNECT_TIMEOUT_SECONDS = 60

# Generate random 6-digit code
def generate_random_code():
    return ''.join(random.choices(string.digits, k=6))


@app.post("/generate_code")
async def generate_code():
    while True:
        code = generate_random_code()
        if code not in valid_codes:
            valid_codes.add(code)
            print(f"Generated new code: {code}")
            return {"code": code}


# Utility: emit current persistent members to room (client_ids list)
async def emit_room_members(code):
    room_map = clients_in_room.get(code, {})
    members = list(room_map.keys())
    await sio.emit("room_members", {"members": members}, room=code)


@sio.event
async def connect(sid, environ):
    print(f"Socket connected: {sid}")


@sio.event
async def action(sid, data):
    info = connected.get(sid)
    if not info:
        print(f"Received action from unknown sid {sid}")
        return

    code = info["code"]
    action_type = data.get("action") if isinstance(data, dict) else None

    if not action_type:
        print(f"Invalid action data from sid {sid}: {data}")
        return

    # MERGE: expect fileNames list
    if action_type == "merge":
        file_names = data.get("fileNames", [])
        if not isinstance(file_names, list):
            print(f"Invalid fileNames payload for merge from {sid}: {file_names}")
            return
        print(f"Received MERGE with files {file_names} in room {code} from {sid}")

        await sio.emit("action", {
            "action": "merge",
            "fileNames": file_names
        }, room=code)
        return

    # For split / convert: expect single fileName
    file_name = data.get("fileName")
    if not file_name:
        print(f"Missing fileName for action: {data}")
        return

    print(f"Received action '{action_type}' with file '{file_name}' in room {code} from {sid}")

    await sio.emit("action", {
        "action": action_type,
        "fileName": file_name
    }, room=code)


@sio.event
async def join_code(sid, data):
    """
    Expected data:
      {
        "code": "123456",
        "client_id": "<uuid>",   # optional
        "role": "web" or "phone" # optional
      }
    """
    if isinstance(data, dict):
        code = data.get("code")
        client_id = data.get("client_id")
        role = data.get("role")
    else:
        # legacy: data may just be the code string
        code = data
        client_id = None
        role = None

    if not code:
        await sio.emit("invalid_code", room=sid)
        return

    print(f"Socket {sid} trying to join code: {code} as {role} (client_id provided: {bool(client_id)})")

    # Validate code
    if code not in valid_codes:
        print(f"Socket {sid} attempted to join invalid/expired code {code}")
        await sio.emit("invalid_code", room=sid)
        return

    # Ensure a persistent client_id exists
    if not client_id:
        client_id = str(uuid.uuid4())
        await sio.emit("client_id_assigned", {"client_id": client_id}, room=sid)
        print(f"Assigned new client_id {client_id} to sid {sid}")

    # Ensure room map exists
    room_map = clients_in_room.setdefault(code, {})

    # If this client_id already had an old sid, clean it up
    old_sid = room_map.get(client_id)
    if old_sid and old_sid != sid:
        connected.pop(old_sid, None)
        try:
            await sio.leave_room(old_sid, code)
        except Exception:
            pass
        print(f"Replaced old sid {old_sid} with new sid {sid} for client {client_id}")

    # Put new sid into mappings
    room_map[client_id] = sid
    connected[sid] = {"code": code, "client_id": client_id, "role": role}

    # Join the socketio room
    await sio.enter_room(sid, code)

    # Cancel reconnect timer if running
    timer = reconnect_timers.pop(code, None)
    if timer is not None and not timer.done():
        timer.cancel()
        print(f"Reconnect timer for room {code} cancelled because a peer rejoined")

    # Notify everyone
    await emit_room_members(code)
    await sio.emit("joined", {"sid": sid, "client_id": client_id, "role": role}, room=code)

    # Pairing logic
    persisted_count = len(room_map)
    online_count = len([s for s in room_map.values() if s])
    if persisted_count >= 2 and online_count >= 2:
        await sio.emit("paired", room=code)
    else:
        await sio.emit("waiting_for_reconnection", {"message": "Waiting for peer to connect..."}, room=code)


@sio.event
async def disconnect(sid):
    info = connected.pop(sid, None)
    if not info:
        print(f"Socket {sid} disconnected but had no associated mapping")
        return

    code = info["code"]
    client_id = info["client_id"]
    print(f"Socket {sid} (client_id={client_id}) disconnected from code {code}")

    room_map = clients_in_room.get(code)
    if room_map is None:
        print(f"Room {code} already missing on disconnect of {sid}")
        return

    room_map[client_id] = None

    persisted_clients = list(room_map.keys())
    online_clients = [cid for cid, s in room_map.items() if s]
    offline_clients = [cid for cid, s in room_map.items() if not s]

    print(f"Room {code} persisted={persisted_clients} online={online_clients} offline={offline_clients}")

    if len(persisted_clients) <= 1:
        valid_codes.discard(code)
        clients_in_room.pop(code, None)
        timer = reconnect_timers.pop(code, None)
        if timer and not timer.done():
            timer.cancel()
        print(f"Code {code} expired immediately (only one persisted client existed)")
        await sio.emit("roomClosed", {"reason": "peer_never_connected_or_left"}, room=code)
        return

    if len(online_clients) >= 1:
        await sio.emit("waiting_for_reconnection", {"message": "Peer disconnected, waiting for reconnection..."}, room=code)

        if code in reconnect_timers:
            print(f"Reconnect timer already running for {code}, skipping start")
            return

        async def timeout_task(room_code):
            try:
                print(f"Reconnect timer started for {room_code} ({RECONNECT_TIMEOUT_SECONDS}s)")
                await asyncio.sleep(RECONNECT_TIMEOUT_SECONDS)
                room_map_inner = clients_in_room.get(room_code, {})
                online_after = [cid for cid, s in room_map_inner.items() if s]
                if len(online_after) == 0:
                    valid_codes.discard(room_code)
                    clients_in_room.pop(room_code, None)
                    print(f"Code {room_code} expired after reconnect timeout (no one rejoined)")
                    await sio.emit("roomClosed", {"reason": "timeout"}, room=room_code)
                else:
                    print(f"Reconnect timer ended for {room_code}, some rejoined: {online_after}")
            except asyncio.CancelledError:
                print(f"Reconnect timer cancelled for {room_code} because someone rejoined")
            finally:
                reconnect_timers.pop(room_code, None)

        task = asyncio.create_task(timeout_task(code))
        reconnect_timers[code] = task
    else:
        valid_codes.discard(code)
        clients_in_room.pop(code, None)
        timer = reconnect_timers.pop(code, None)
        if timer and not timer.done():
            timer.cancel()
        print(f"Room {code} expired immediately on disconnect (no online clients)")
        await sio.emit("roomClosed", {"reason": "no_online_clients"}, room=code)


@sio.event
async def leave_room(sid, data):
    if isinstance(data, dict):
        code = data.get("code")
        client_id = data.get("client_id")
    else:
        return

    print(f"leave_room: sid={sid} client_id={client_id} code={code}")
    connected.pop(sid, None)
    room_map = clients_in_room.get(code, {})
    if client_id in room_map:
        room_map.pop(client_id, None)

    if not room_map or len(room_map.keys()) < 2:
        valid_codes.discard(code)
        clients_in_room.pop(code, None)
        timer = reconnect_timers.pop(code, None)
        if timer and not timer.done():
            timer.cancel()
        await sio.emit("roomClosed", {"reason": "peer_left"}, room=code)
    else:
        await emit_room_members(code)


@app.post("/upload/{code}")
async def upload_file(
    code: str,
    files: List[UploadFile] = File(...),
):
    if code not in valid_codes:
        raise HTTPException(status_code=404, detail="Invalid or expired code")

    dir_path = os.path.join(UPLOAD_DIR, code)
    os.makedirs(dir_path, exist_ok=True)

    file_names = []

    if len(files) == 0:
        raise HTTPException(status_code=400, detail="No files uploaded")

    for f in files:
        path = os.path.join(dir_path, f.filename)
        try:
            with open(path, "wb") as buffer:
                shutil.copyfileobj(f.file, buffer)
            file_names.append(f.filename)
        except Exception as e:
            print(f"Error saving file {f.filename}: {e}")
            raise HTTPException(status_code=500, detail="File saving failed on server")

    print(f"Files uploaded successfully for code {code}: {file_names}")
    return {"status": "File(s) uploaded successfully. Waiting for mobile action signal.", "files": file_names}


@app.get("/download/{code}/{filename}")
async def download_file(code: str, filename: str):
    file_path = os.path.join(UPLOAD_DIR, code, filename)
    if os.path.isfile(file_path):
        return FileResponse(path=file_path, filename=filename, media_type='application/pdf')
    else:
        raise HTTPException(status_code=404, detail="File not found")


@app.post("/upload_processed/{code}")
async def upload_processed_file(code: str, file: UploadFile = File(...)):
    dir_path = os.path.join(UPLOAD_DIR, code)
    os.makedirs(dir_path, exist_ok=True)
    file_location = os.path.join(dir_path, file.filename)

    with open(file_location, "wb") as buffer:
        shutil.copyfileobj(file.file, buffer)

    print(f"Processed file {file.filename} uploaded for code {code}")

    await sio.emit("processed_ready", {"fileName": file.filename}, room=code)
    return {"status": "Processed file uploaded and ready"}
