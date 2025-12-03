import React, { useState, useEffect, useRef, useCallback } from "react";
import { io } from "socket.io-client";
import { QRCodeSVG } from "qrcode.react";

const SERVER_URL = "http://192.168.100.121:9000";

const PDFTool = () => {
  const [files, setFiles] = useState([]);
  const [code, setCode] = useState(() => localStorage.getItem("currentCode") || "");
  const [peerConnected, setPeerConnected] = useState(false);
  const [status, setStatus] = useState("Not connected");
  const [downloadUrl, setDownloadUrl] = useState("");
  const [, setReconnectCountdown] = useState(0);

  const socketRef = useRef(null);
  const reconnectTimerRef = useRef(null);
  const wasPeerConnectedRef = useRef(JSON.parse(localStorage.getItem("wasPeerConnected") || "false"));
  const peerConnectedRef = useRef(false);

  useEffect(() => {
    peerConnectedRef.current = peerConnected;
  }, [peerConnected]);

  const clearReconnectTimer = useCallback(() => {
    if (reconnectTimerRef.current) {
      clearInterval(reconnectTimerRef.current);
      reconnectTimerRef.current = null;
      setReconnectCountdown(0);
    }
  }, []);

  const startReconnectTimer = useCallback(() => {
    clearReconnectTimer();
    let remaining = 60;
    setReconnectCountdown(remaining);
    setStatus(`⏳ Waiting for peer to reconnect...`);

    reconnectTimerRef.current = setInterval(() => {
      remaining -= 1;
      setReconnectCountdown(remaining);
      setStatus(`⏳ Waiting for peer to reconnect... (${remaining}s)`);

      if (remaining <= 0) {
        clearReconnectTimer();
        setStatus("❌ Peer did not reconnect. Room closed.");
        setPeerConnected(false);
        socketRef.current?.disconnect();
        localStorage.removeItem("currentCode");
        localStorage.removeItem("wasPeerConnected");
        setCode("");
      }
    }, 1000);
  }, [clearReconnectTimer]);

  const fetchCodeFromServer = async () => {
    try {
      const res = await fetch(`${SERVER_URL}/generate_code`, { method: "POST" });
      const data = await res.json();
      if (data.code) {
        if (socketRef.current) socketRef.current.disconnect();
        socketRef.current = null;
        clearReconnectTimer();
        setPeerConnected(false);
        wasPeerConnectedRef.current = false;

        setCode(data.code);
        localStorage.setItem("currentCode", data.code);
        localStorage.setItem("wasPeerConnected", "false");
        setStatus("Waiting for peer to connect...");
      }
    } catch (error) {
      setStatus("Failed to generate code from server");
    }
  };

  // Socket setup
  useEffect(() => {
    if (!code) return;

    const socket = io(SERVER_URL, { autoConnect: false, reconnection: false });
    socketRef.current = socket;

    socket.on("connect", () => {
      setStatus("Waiting for peer to connect...");
      socket.emit("join_code", { code, role: "web" });
    });

    socket.on("paired", () => {
      setPeerConnected(true);
      wasPeerConnectedRef.current = true;
      localStorage.setItem("wasPeerConnected", "true");
      clearReconnectTimer();
      setStatus("✅ Paired with Mobile App");
    });

    socket.on("waiting_for_reconnection", ({ message } = {}) => {
      setPeerConnected(false);
      if (wasPeerConnectedRef.current) {
        startReconnectTimer();
      } else {
        setStatus(message || "⏳ Waiting for peer to connect...");
      }
    });

    socket.on("processed_ready", ({ fileName } = {}) => {
      if (fileName) {
        setStatus("✅ Processed file ready to download");
        setDownloadUrl(`${SERVER_URL}/download/${code}/${fileName}`);
      }
    });

    const handleRoomClosed = () => {
      clearReconnectTimer();
      setPeerConnected(false);
      setDownloadUrl("");
      setStatus("❌ Disconnected. Generate a new code");
      localStorage.removeItem("currentCode");
      localStorage.removeItem("wasPeerConnected");
      setCode("");
      socket.disconnect();
    };

    socket.on("invalid_code", handleRoomClosed);
    socket.on("code_expired", handleRoomClosed);

    socket.on("disconnect", () => {
      if (wasPeerConnectedRef.current && !peerConnectedRef.current) {
        setStatus("❌ Peer did not reconnect. Generate a new code.");
        setCode("");
        setDownloadUrl("");
        localStorage.removeItem("currentCode");
        localStorage.removeItem("wasPeerConnected");
        wasPeerConnectedRef.current = false;
      } else {
        setStatus("⚠️ Disconnected from server");
      }
    });

    if (!socket.connected) socket.connect();

    return () => {
      clearReconnectTimer();
      socket.disconnect();
    };
  }, [code, clearReconnectTimer, startReconnectTimer]);

  const handleFileChange = (e) => {
    setFiles(Array.from(e.target.files || []));
  };

const handleAction = async (actionType) => {
  if (!files || files.length === 0) return alert("Please select PDF file(s) first");

  if ((actionType === "split" || actionType === "convert") && files.length > 1) {
    return alert(`${actionType} only allows 1 file at a time`);
  }

  if (!code) return alert("Please generate a connection code first");

  setStatus(`Uploading file(s) for ${actionType}...`);
  const formData = new FormData();
  files.forEach(f => formData.append("files", f));

  try {
    const res = await fetch(`${SERVER_URL}/upload/${code}`, { method: "POST", body: formData });
    if (!res.ok) {
      setStatus("❌ File upload failed");
      return;
    }

    setStatus(`File(s) uploaded. Sending ${actionType} request to server...`);

    if (actionType === "merge") {
      // emit the full list
      socketRef.current.emit("action", {
        action: "merge",
        fileNames: files.map(f => f.name)
      });
    } else {
      // single file actions
      socketRef.current.emit("action", {
        action: actionType,
        fileName: files[0].name
      });
    }
  } catch (error) {
    setStatus("❌ Upload error: " + error.message);
  }
};


  const handleDownload = () => downloadUrl && window.open(downloadUrl, "_blank");

  return (
    <div style={styles.container}>
      <h2 style={styles.title}>📄 PDF Toolbox</h2>
      <p style={styles.instructionText}>
        Press "Generate Code" to create a connection code. The mobile app will connect automatically.
      </p>

      <div style={styles.codeContainer}>
        <strong>Connection Code:</strong>
        <span style={styles.codeText}>{code || "—"}</span>
        {code && <div style={styles.qrcode}><QRCodeSVG value={code} size={150} bgColor="#fff" fgColor="#e91e63" /></div>}
      </div>

      <button onClick={fetchCodeFromServer} style={styles.generateButton}>Generate Code</button>

      <div style={styles.uploadSection}>
        <input
          type="file"
          accept=".pdf"
          onChange={handleFileChange}
          style={styles.input}
          multiple // allows multiple selection
        />
      </div>

      <div style={styles.status}>
        <strong>Status:</strong> <span style={{ color: peerConnected ? "green" : "red" }}>
          {status}
        </span>
      </div>

      {downloadUrl && <button onClick={handleDownload} style={styles.downloadButton}>⬇️ Download Converted File</button>}

      <div style={styles.divider} />

      <div style={styles.actions}>
        <button onClick={() => handleAction("merge")} style={styles.actionButton} disabled={!files.length || !code}>📎 Merge</button>
        <button onClick={() => handleAction("split")} style={styles.actionButton} disabled={!files.length || !code}>✂️ Split</button>
        <button onClick={() => handleAction("convert")} style={styles.actionButton} disabled={!files.length || !code}>🔄 Convert</button>
      </div>
    </div>
  );
};

const styles = {
  container: { backgroundColor: "#fff", padding: 40, width: "90%", maxWidth: 600, margin: "40px auto", borderRadius: 16, boxShadow: "0 12px 24px rgba(0,0,0,0.1)", fontFamily: "Segoe UI, sans-serif", textAlign: "center", border: "2px solid #e91e63", transition: "all 0.3s ease-in-out" },
  title: { fontSize: 28, color: "#e91e63", marginBottom: 20, fontWeight: 600 },
  instructionText: { fontSize: 16, color: "#555", marginBottom: 25, lineHeight: 1.5 },
  codeContainer: { marginBottom: 20 },
  codeText: { marginLeft: 10, fontSize: 24, fontWeight: "bold", color: "#e91e63", userSelect: "all" },
  qrcode: { marginTop: 15 },
  generateButton: { backgroundColor: "#e91e63", color: "#fff", border: "none", padding: "12px 30px", fontSize: 16, borderRadius: 8, cursor: "pointer", fontWeight: 600, marginBottom: 25 },
  uploadSection: { marginBottom: 20 },
  input: { padding: 10, fontSize: 16, borderRadius: 6, border: "1px solid #ccc", width: "100%", maxWidth: 300 },
  status: { marginTop: 20, fontWeight: 600, fontSize: 16, color: "#e91e63" },
  downloadButton: { marginTop: 20, backgroundColor: "#4caf50", color: "#fff", border: "none", padding: "12px 30px", fontSize: 16, borderRadius: 8, cursor: "pointer", fontWeight: 500, transition: "background 0.3s" },
  divider: { height: 1, backgroundColor: "#e91e63", margin: "30px 0", width: "100%" },
  actions: { display: "flex", justifyContent: "space-around", flexWrap: "wrap", gap: 15 },
  actionButton: { backgroundColor: "#fff", color: "#e91e63", border: "2px solid #e91e63", padding: "12px 24px", fontSize: 16, borderRadius: 8, cursor: "pointer", fontWeight: 500, transition: "all 0.3s ease-in-out" },
};

export default PDFTool;
