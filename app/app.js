const startButton = document.getElementById("startButton");
const stopButton = document.getElementById("stopButton");
const thresholdInput = document.getElementById("threshold");
const thresholdValue = document.getElementById("thresholdValue");
const calmDelaySelect = document.getElementById("calmDelay");
const currentDb = document.getElementById("currentDb");
const meterFill = document.getElementById("meterFill");
const songInput = document.getElementById("songInput");
const songPlayer = document.getElementById("songPlayer");
const testSong = document.getElementById("testSong");
const statusText = document.getElementById("statusText");

let audioContext;
let analyser;
let microphoneSource;
let animationFrame;
let isListening = false;
let lastAboveThreshold = 0;
let songReady = false;
let smoothedDb = 0;

const updateThresholdLabel = () => {
  thresholdValue.textContent = `${thresholdInput.value} dB`;
};

const setStatus = (message) => {
  statusText.textContent = message;
};

const updateMeter = (dbValue) => {
  currentDb.textContent = `${dbValue.toFixed(1)} dB`;
  const normalized = Math.max(0, Math.min(1, (dbValue - 35) / 65));
  meterFill.style.width = `${normalized * 100}%`;
};

const stopSong = () => {
  if (!songPlayer.paused) {
    songPlayer.pause();
    songPlayer.currentTime = 0;
  }
};

const playSong = () => {
  if (!songReady) {
    setStatus("Choisis une chanson pour activer la musique.");
    return;
  }
  if (songPlayer.paused) {
    songPlayer.play().catch(() => {
      setStatus("Lecture bloquée. Clique sur 'Tester la chanson' pour autoriser la lecture.");
    });
  }
};

const setupAudio = async () => {
  if (audioContext) {
    return;
  }
  audioContext = new (window.AudioContext || window.webkitAudioContext)();
  const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
  microphoneSource = audioContext.createMediaStreamSource(stream);
  analyser = audioContext.createAnalyser();
  analyser.fftSize = 2048;
  microphoneSource.connect(analyser);
};

const calculateDb = () => {
  const buffer = new Float32Array(analyser.fftSize);
  analyser.getFloatTimeDomainData(buffer);
  let sumSquares = 0;
  for (let i = 0; i < buffer.length; i += 1) {
    sumSquares += buffer[i] * buffer[i];
  }
  const rms = Math.sqrt(sumSquares / buffer.length);
  const dbfs = 20 * Math.log10(rms + 1e-8);
  const db = Math.max(0, Math.min(100, 100 + dbfs));
  smoothedDb = smoothedDb ? smoothedDb * 0.85 + db * 0.15 : db;
  return smoothedDb;
};

const monitorAudio = () => {
  if (!isListening || !analyser) {
    return;
  }

  const dbValue = calculateDb();
  updateMeter(dbValue);

  const threshold = Number(thresholdInput.value);
  const calmDelay = Number(calmDelaySelect.value);
  const now = Date.now();

  if (dbValue >= threshold) {
    lastAboveThreshold = now;
    setStatus("Bruit élevé : la musique est lancée.");
    playSong();
  } else if (songReady && !songPlayer.paused) {
    if (now - lastAboveThreshold >= calmDelay) {
      setStatus("Niveau revenu au calme : musique stoppée.");
      stopSong();
    } else {
      setStatus("Le calme revient, attente de confirmation...");
    }
  } else {
    setStatus("Niveau correct.");
  }

  animationFrame = requestAnimationFrame(monitorAudio);
};

const startListening = async () => {
  try {
    await setupAudio();
    if (audioContext.state === "suspended") {
      await audioContext.resume();
    }
    isListening = true;
    lastAboveThreshold = Date.now();
    startButton.disabled = true;
    stopButton.disabled = false;
    setStatus("Écoute active.");
    monitorAudio();
  } catch (error) {
    setStatus("Accès au micro refusé ou indisponible.");
  }
};

const stopListening = () => {
  isListening = false;
  if (animationFrame) {
    cancelAnimationFrame(animationFrame);
  }
  stopSong();
  startButton.disabled = false;
  stopButton.disabled = true;
  setStatus("Écoute arrêtée.");
};

startButton.addEventListener("click", startListening);
stopButton.addEventListener("click", stopListening);

thresholdInput.addEventListener("input", updateThresholdLabel);

songInput.addEventListener("change", (event) => {
  const file = event.target.files[0];
  if (!file) {
    songReady = false;
    testSong.disabled = true;
    setStatus("Choisis une chanson pour l'activer.");
    return;
  }
  songPlayer.src = URL.createObjectURL(file);
  songReady = true;
  testSong.disabled = false;
  setStatus(`Chanson chargée : ${file.name}`);
});

testSong.addEventListener("click", () => {
  if (!songReady) {
    return;
  }
  if (songPlayer.paused) {
    songPlayer.play().catch(() => {
      setStatus("Lecture bloquée : autorise l'audio en cliquant sur la page.");
    });
  } else {
    stopSong();
  }
});

updateThresholdLabel();
