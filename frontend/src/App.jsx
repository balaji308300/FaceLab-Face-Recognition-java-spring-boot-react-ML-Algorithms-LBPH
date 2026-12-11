import { useCallback, useEffect, useRef, useState } from "react";
import {
  Activity,
  Camera,
  Check,
  ChevronDown,
  CircleHelp,
  Images,
  ScanFace,
  ShieldCheck,
  Trash2,
  UserRoundPlus,
  UsersRound,
  Video,
  VideoOff,
  X,
} from "lucide-react";

const API_BASE = import.meta.env.VITE_API_BASE_URL || "http://localhost:8080/api";
const CAPTURE_SAMPLE_COUNT = 25;
const CAPTURE_INTERVAL_MS = 220;

async function request(path, options = {}) {
  const response = await fetch(`${API_BASE}${path}`, {
    ...options,
    headers: {
      ...(options.body ? { "Content-Type": "application/json" } : {}),
      ...options.headers,
    },
  });
  if (response.status === 204) return null;
  const payload = await response.json().catch(() => ({}));
  if (!response.ok) {
    throw new Error(payload.detail || payload.message || `Request failed (${response.status})`);
  }
  return payload;
}

function App() {
  const videoRef = useRef(null);
  const canvasRef = useRef(null);
  const fileInputRef = useRef(null);
  const streamRef = useRef(null);
  const recognitionBusy = useRef(false);
  const [cameraOn, setCameraOn] = useState(false);
  const [liveMode, setLiveMode] = useState(false);
  const [stream, setStream] = useState(null);
  const [name, setName] = useState("");
  const [selectedFiles, setSelectedFiles] = useState([]);
  const [people, setPeople] = useState([]);
  const [modelReady, setModelReady] = useState(false);
  const [recognition, setRecognition] = useState(null);
  const [busy, setBusy] = useState("");
  const [captureProgress, setCaptureProgress] = useState(null);
  const [expandedPersonId, setExpandedPersonId] = useState(null);
  const [samplesByPerson, setSamplesByPerson] = useState({});
  const [loadingSamples, setLoadingSamples] = useState(null);
  const [selectedSample, setSelectedSample] = useState(null);
  const [notice, setNotice] = useState({ kind: "", text: "" });

  const showNotice = (kind, text) => setNotice({ kind, text });

  const loadData = useCallback(async () => {
    try {
      const [personList, model] = await Promise.all([
        request("/people"),
        request("/model/status"),
      ]);
      setPeople(personList);
      setModelReady(model.ready);
      return personList;
    } catch (error) {
      showNotice("error", `Could not connect to the backend: ${error.message}`);
      return null;
    }
  }, []);

  useEffect(() => {
    loadData();
  }, [loadData]);

  useEffect(() => {
    if (videoRef.current && stream) {
      videoRef.current.srcObject = stream;
    }
  }, [stream]);

  useEffect(() => () => {
    streamRef.current?.getTracks().forEach((track) => track.stop());
  }, []);

  const captureFrame = useCallback((quality = 0.88) => {
    const video = videoRef.current;
    const canvas = canvasRef.current;
    if (!video || !canvas || video.readyState < 2) {
      throw new Error("Wait for the camera preview to become ready.");
    }
    canvas.width = video.videoWidth;
    canvas.height = video.videoHeight;
    const context = canvas.getContext("2d");
    context.drawImage(video, 0, 0, canvas.width, canvas.height);
    return canvas.toDataURL("image/jpeg", quality);
  }, []);

  async function prepareUploadedImage(file) {
    const source = await new Promise((resolve, reject) => {
      const reader = new FileReader();
      reader.onload = () => resolve(reader.result);
      reader.onerror = () => reject(new Error(`Could not read ${file.name}.`));
      reader.readAsDataURL(file);
    });
    const image = new Image();
    image.src = source;
    await new Promise((resolve, reject) => {
      image.onload = resolve;
      image.onerror = () => reject(new Error(`${file.name} is not a readable image.`));
    });

    const scale = Math.min(1, 800 / Math.max(image.naturalWidth, image.naturalHeight));
    const canvas = document.createElement("canvas");
    canvas.width = Math.round(image.naturalWidth * scale);
    canvas.height = Math.round(image.naturalHeight * scale);
    canvas.getContext("2d").drawImage(image, 0, 0, canvas.width, canvas.height);
    return canvas.toDataURL("image/jpeg", 0.82);
  }

  const recognizeFrame = useCallback(async (imageData) => {
    const result = await request("/faces/recognize", {
      method: "POST",
      body: JSON.stringify({ imageData }),
    });
    setRecognition(result);
    return result;
  }, []);

  useEffect(() => {
    if (!liveMode || !cameraOn) return undefined;
    const timer = window.setInterval(async () => {
      if (recognitionBusy.current || videoRef.current?.readyState < 2) return;
      recognitionBusy.current = true;
      try {
        await recognizeFrame(captureFrame());
      } catch (error) {
        showNotice("error", error.message);
        setLiveMode(false);
      } finally {
        recognitionBusy.current = false;
      }
    }, 850);
    return () => window.clearInterval(timer);
  }, [cameraOn, captureFrame, liveMode, recognizeFrame]);

  async function startCamera() {
    try {
      const nextStream = await navigator.mediaDevices.getUserMedia({
        audio: false,
        video: { facingMode: "user", width: { ideal: 640 }, height: { ideal: 480 } },
      });
      streamRef.current = nextStream;
      setStream(nextStream);
      setCameraOn(true);
      showNotice("success", "Camera is ready. Center a face in the frame.");
    } catch (error) {
      showNotice("error", `Camera could not be started: ${error.message}`);
    }
  }

  function stopCamera() {
    streamRef.current?.getTracks().forEach((track) => track.stop());
    streamRef.current = null;
    setStream(null);
    setCameraOn(false);
    setLiveMode(false);
    setRecognition(null);
  }

  async function enrollFace(event) {
    event.preventDefault();
    if (!name.trim()) {
      showNotice("error", "Enter a person's name before capturing a sample.");
      return;
    }
    setLiveMode(false);
    setBusy("enroll");
    try {
      let images;
      if (selectedFiles.length > 0) {
        if (selectedFiles.length < 20 || selectedFiles.length > 25) {
          throw new Error("Choose between 20 and 25 face images for one person.");
        }
        images = [];
        for (let index = 0; index < selectedFiles.length; index += 1) {
          images.push(await prepareUploadedImage(selectedFiles[index]));
          setCaptureProgress({
            captured: images.length,
            total: selectedFiles.length,
            stage: "preparing",
          });
        }
      } else {
        images = [];
        for (let index = 0; index < CAPTURE_SAMPLE_COUNT; index += 1) {
          if (!streamRef.current) {
            throw new Error("Camera stopped before face capture finished.");
          }
          images.push(captureFrame(0.76));
          setCaptureProgress({
            captured: images.length,
            total: CAPTURE_SAMPLE_COUNT,
            stage: "capturing",
          });
          if (index < CAPTURE_SAMPLE_COUNT - 1) {
            await new Promise((resolve) => window.setTimeout(resolve, CAPTURE_INTERVAL_MS));
          }
        }
      }
      setCaptureProgress({
        captured: images.length,
        total: images.length,
        stage: "saving",
      });
      const saved = await request("/faces/enroll/batch", {
        method: "POST",
        body: JSON.stringify({ name: name.trim(), images }),
      });
      setName("");
      setSelectedFiles([]);
      if (fileInputRef.current) fileInputRef.current.value = "";
      const refreshedPeople = await loadData();
      const personSamples = await request(`/people/${saved.person.id}/samples`);
      setSamplesByPerson((current) => ({ ...current, [saved.person.id]: personSamples }));
      setExpandedPersonId(saved.person.id);
      showNotice("success", `Saved ${saved.savedSampleCount} face samples for ${saved.person.name}${saved.skippedFrameCount ? ` (${saved.skippedFrameCount} frames had no detected face)` : ""}.`);
      if (!refreshedPeople) {
        showNotice("error", "Samples were saved, but the people list could not be refreshed.");
      }
    } catch (error) {
      showNotice("error", error.message);
    } finally {
      setBusy("");
      setCaptureProgress(null);
    }
  }

  async function toggleSamples(person) {
    if (expandedPersonId === person.id) {
      setExpandedPersonId(null);
      return;
    }
    setExpandedPersonId(person.id);
    if (samplesByPerson[person.id]) return;

    setLoadingSamples(person.id);
    try {
      const samples = await request(`/people/${person.id}/samples`);
      setSamplesByPerson((current) => ({ ...current, [person.id]: samples }));
    } catch (error) {
      showNotice("error", error.message);
    } finally {
      setLoadingSamples(null);
    }
  }

  async function trainModel() {
    setBusy("train");
    try {
      const result = await request("/model/train", { method: "POST" });
      setModelReady(true);
      showNotice("success", `${result.message} Trained with ${result.sampleCount} samples from ${result.peopleCount} people.`);
    } catch (error) {
      showNotice("error", error.message);
    } finally {
      setBusy("");
    }
  }

  async function deletePerson(person) {
    if (!window.confirm(`Delete ${person.name} and all saved face samples?`)) return;
    try {
      await request(`/people/${person.id}`, { method: "DELETE" });
      setSamplesByPerson((current) => {
        const next = { ...current };
        delete next[person.id];
        return next;
      });
      if (expandedPersonId === person.id) setExpandedPersonId(null);
      setModelReady(false);
      showNotice("success", `${person.name} and their samples were deleted. Retrain the model to update recognition.`);
      await loadData();
    } catch (error) {
      showNotice("error", error.message);
    }
  }

  const box = recognition?.box;
  const label = recognition?.recognized
    ? recognition.name
    : recognition?.status === "UNKNOWN"
      ? "Unknown"
      : recognition?.status === "MODEL_NOT_TRAINED"
        ? "Train model"
        : recognition?.status === "NO_FACE"
          ? "No face"
          : "";

  return (
    <main className="app-shell">
      <header className="topbar">
        <a className="brand" href="#" aria-label="FaceLab home">
          <span className="brand-icon"><ScanFace size={22} /></span>
          <span>facelab<span className="brand-dot">.</span></span>
        </a>
        <div className="topbar-right">
          <span className="privacy-note"><ShieldCheck size={15} /> Local demo</span>
          <span className={`model-pill ${modelReady ? "ready" : ""}`}>
            <span className="status-dot" />
            {modelReady ? "Model trained" : "Model not trained"}
          </span>
        </div>
      </header>

      <section className="hero">
        <div className="eyebrow"><span /> COMPUTER VISION STUDIO</div>
        <h1>Face recognition,<br /><span>made visible.</span></h1>
        <p>Enroll labeled face samples, train an LBPH model, and see predictions drawn live over the camera feed.</p>
      </section>

      {notice.text && (
        <div className={`notice ${notice.kind}`} role="status">
          {notice.kind === "success" ? <Check size={17} /> : <CircleHelp size={17} />}
          <span>{notice.text}</span>
          <button type="button" className="notice-close" onClick={() => setNotice({ kind: "", text: "" })} aria-label="Dismiss">×</button>
        </div>
      )}

      <section className="workspace">
        <div className="camera-card card">
          <div className="card-heading">
            <div>
              <span className="step-label">01 / LIVE CAMERA</span>
              <h2>Capture & recognize</h2>
            </div>
            <span className={`live-indicator ${liveMode ? "active" : ""}`}>
              <span /> {liveMode ? "LIVE" : "STANDBY"}
            </span>
          </div>

          <div className={`camera-frame ${cameraOn ? "camera-active" : ""}`}>
            {cameraOn ? (
              <>
                <video ref={videoRef} autoPlay playsInline muted />
                {box && label && (
                  <div
                    className={`face-box ${recognition?.recognized ? "matched" : "unmatched"}`}
                    style={{
                      left: `${(box.x / recognition.frameWidth) * 100}%`,
                      top: `${(box.y / recognition.frameHeight) * 100}%`,
                      width: `${(box.width / recognition.frameWidth) * 100}%`,
                      height: `${(box.height / recognition.frameHeight) * 100}%`,
                    }}
                  >
                    <span className="face-label">{label}</span>
                  </div>
                )}
                {!recognition?.box && (
                  <div className="scan-guide"><span /><span /><span /><span /></div>
                )}
                <span className="frame-caption"><span /> CAMERA INPUT</span>
              </>
            ) : (
              <div className="camera-placeholder">
                <div className="placeholder-icon"><Camera size={28} /></div>
                <strong>Your camera preview appears here</strong>
                <span>Allow camera access to start capturing</span>
              </div>
            )}
          </div>
          <canvas ref={canvasRef} className="capture-canvas" />

          <div className="camera-controls">
            {!cameraOn ? (
              <button type="button" className="button button-primary" onClick={startCamera}>
                <Video size={17} /> Start camera
              </button>
            ) : (
              <button type="button" className="button button-secondary" onClick={stopCamera}>
                <VideoOff size={17} /> Stop camera
              </button>
            )}
            <button
              type="button"
              className={`button ${liveMode ? "button-live" : "button-secondary"}`}
              disabled={!cameraOn}
              onClick={() => setLiveMode((current) => !current)}
            >
              <Activity size={17} /> {liveMode ? "Stop live prediction" : "Start live prediction"}
            </button>
          </div>

          <div className="recognition-result">
            <div className={`result-icon ${recognition?.recognized ? "matched" : ""}`}>
              <ScanFace size={20} />
            </div>
            <div className="result-copy">
              <span className="result-caption">PREDICTION</span>
              <strong>{recognition ? label : "Waiting for a face…"}</strong>
            </div>
            {recognition?.distance != null && (
              <span className="distance-chip">LBPH distance {recognition.distance.toFixed(1)}</span>
            )}
          </div>
          <p className="camera-hint">The rectangle follows the largest detected face. Predictions update while live mode is on.</p>
        </div>

        <aside className="side-column">
          <div className="card enroll-card">
            <div className="card-heading">
              <div>
                <span className="step-label">02 / FACE ENROLLMENT</span>
                <h2>Add a person</h2>
              </div>
              <span className="heading-icon"><UserRoundPlus size={19} /></span>
            </div>
            <p className="card-description">Enter a label and capture 25 frames in one click. The backend crops detected faces and saves the samples.</p>
            <form onSubmit={enrollFace}>
              <label htmlFor="person-name">PERSON LABEL</label>
              <input
                id="person-name"
                value={name}
                onChange={(event) => setName(event.target.value)}
                placeholder="e.g. Alex Morgan"
                maxLength={100}
              />
              <label className="upload-label" htmlFor="face-images">OR SELECT FACE IMAGES</label>
              <input
                ref={fileInputRef}
                id="face-images"
                className="file-input"
                type="file"
                accept="image/*"
                multiple
                onChange={(event) => {
                  const files = Array.from(event.target.files || []);
                  setSelectedFiles(files);
                  if (files.length > 25) {
                    showNotice("error", "Select no more than 25 images for one person.");
                  } else {
                    setNotice({ kind: "", text: "" });
                  }
                }}
              />
              <label className="file-picker" htmlFor="face-images">
                <Images size={15} />
                <span>{selectedFiles.length ? `${selectedFiles.length} image${selectedFiles.length === 1 ? "" : "s"} selected` : "Choose 20–25 images"}</span>
              </label>
              <button
                className="button button-primary full-width"
                type="submit"
                disabled={busy !== "" || (selectedFiles.length === 0 && !cameraOn) || selectedFiles.length > 25 || (selectedFiles.length > 0 && selectedFiles.length < 20)}
              >
                <Camera size={17} />
                {busy === "enroll" && captureProgress?.stage === "preparing"
                  ? `Preparing ${captureProgress.captured}/${captureProgress.total}…`
                  : busy === "enroll"
                  ? captureProgress?.stage === "saving"
                    ? "Saving face samples…"
                    : `Capturing ${captureProgress?.captured ?? 0}/${captureProgress?.total ?? CAPTURE_SAMPLE_COUNT}…`
                  : selectedFiles.length > 0 ? "Upload & save samples" : "Capture 25 & save"}
              </button>
            </form>
            <div className="capture-note"><span className="note-check"><Check size={12} /></span>Capture 25 frames or upload 20–25 images; at least 20 detected face crops are saved</div>
            {captureProgress && (
              <div className="capture-progress" role="status">
                <div className="progress-track">
                  <span style={{ width: `${(captureProgress.captured / captureProgress.total) * 100}%` }} />
                </div>
                <span>{captureProgress.stage === "saving" ? "Processing face crops…" : `Frame ${captureProgress.captured} of ${captureProgress.total}`}</span>
              </div>
            )}
          </div>

          <div className="card training-card">
            <div className="training-top">
              <div className="training-icon"><Activity size={19} /></div>
              <div><span className="step-label">03 / MODEL TRAINING</span><h2>Train LBPH model</h2></div>
            </div>
            <p className="card-description">For a multi-person test, enroll 4–5 people first. LBPH trains one label per person from the saved samples.</p>
            <div className="training-stats">
              <div><strong>{people.reduce((sum, person) => sum + person.sampleCount, 0)}</strong><span>FACE SAMPLES</span></div>
              <div><strong>{people.length}</strong><span>PEOPLE</span></div>
            </div>
            <button
              type="button"
              className="button button-dark full-width"
              onClick={trainModel}
              disabled={busy !== "" || people.length < 2}
              title={people.length < 2 ? "Enroll at least two people first" : ""}
            >
              {busy === "train" ? "Training model…" : "Train / update model"}
            </button>
            {people.length < 2 && <span className="training-hint">Enroll at least two different people to train.</span>}
          </div>
        </aside>
      </section>

      <section className="people-section card">
        <div className="people-heading">
          <div>
            <span className="step-label">ENROLLED IDENTITIES</span>
            <h2>People in your dataset <span className="count-badge">{people.length}</span></h2>
          </div>
          <span className="dataset-label"><UsersRound size={15} /> MYSQL DATASET</span>
        </div>
        {people.length === 0 ? (
          <div className="empty-people">
            <UsersRound size={20} />
            <span>No people enrolled yet. Start the camera and capture your first face.</span>
          </div>
        ) : (
          <div className="people-list">
            {people.map((person) => (
              <div className="person-entry" key={person.id}>
                <div className="person-row">
                  <div className="person-avatar">{person.name.slice(0, 1).toUpperCase()}</div>
                  <div className="person-details">
                    <strong>{person.name}</strong>
                    <span>{person.sampleCount} {person.sampleCount === 1 ? "sample" : "samples"} · label #{person.id}</span>
                  </div>
                  <button
                    type="button"
                    className={`samples-button ${expandedPersonId === person.id ? "expanded" : ""}`}
                    onClick={() => toggleSamples(person)}
                    aria-expanded={expandedPersonId === person.id}
                  >
                    <Images size={14} /> View images <ChevronDown size={14} />
                  </button>
                  <button type="button" className="icon-button delete-button" onClick={() => deletePerson(person)} title={`Delete ${person.name}`} aria-label={`Delete ${person.name}`}>
                    <Trash2 size={16} />
                  </button>
                </div>
                {expandedPersonId === person.id && (
                  <div className="sample-gallery">
                    {loadingSamples === person.id ? (
                      <span className="gallery-message">Loading saved face images…</span>
                    ) : samplesByPerson[person.id]?.length ? (
                      samplesByPerson[person.id].map((sample, index) => (
                        <button
                          type="button"
                          className="sample-tile"
                          key={sample.id}
                          onClick={() => setSelectedSample(sample.imageData)}
                          title={`Open sample ${index + 1}`}
                        >
                          <img src={sample.imageData} alt={`${person.name} face sample ${index + 1}`} loading="lazy" />
                          <span>{String(index + 1).padStart(2, "0")}</span>
                        </button>
                      ))
                    ) : (
                      <span className="gallery-message">No saved images found for this person.</span>
                    )}
                  </div>
                )}
              </div>
            ))}
          </div>
        )}
      </section>

      {selectedSample && (
        <div className="image-modal" role="presentation" onClick={() => setSelectedSample(null)}>
          <button type="button" className="modal-close" onClick={() => setSelectedSample(null)} aria-label="Close image preview">
            <X size={20} />
          </button>
          <img src={selectedSample} alt="Enlarged face sample" onClick={(event) => event.stopPropagation()} />
        </div>
      )}

      <footer>
        <span>FaceLab <span className="footer-dot">/</span> OpenCV LBPH Recognition</span>
        <span className="footer-note">Demo only · Ask for consent before storing biometric samples</span>
      </footer>
    </main>
  );
}

export default App;
