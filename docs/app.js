"use strict";
// The phone's half of pairing. The format is described in
// app/src/main/java/com/handheldnotify/phone/PairingCode.kt.

const VERSION = 1;
const PURPOSE = new TextEncoder().encode("better-notifier pairing v1");
const LEVELS = { install: 0, scan: 0, camera: 1, allow: 2, send: 3, done: 4, unsupported: 0, blocked: 0 };
const $ = (id) => document.getElementById(id);

let offer = null; // what the console's code said
let answer = ""; // what the console needs back
let worker = null; // the service worker registration
let stream = null; // the camera, while scanning

// ------------------------------------------------------------------- display

function show(step) {
  document.querySelectorAll("[data-step]").forEach((section) => {
    section.hidden = section.dataset.step !== step;
  });
  $("battery").dataset.level = LEVELS[step];
  say("");
}

function say(text) {
  $("message").textContent = text;
}

async function copy(text) {
  try {
    await navigator.clipboard.writeText(text);
    say("Copied.");
  } catch {
    say("The browser did not allow copying.");
  }
}

// --------------------------------------------------------------------- codes

function toBase64Url(bytes) {
  return btoa(String.fromCharCode(...bytes)).replaceAll("+", "-").replaceAll("/", "_").replaceAll("=", "");
}

function fromBase64Url(text) {
  return Uint8Array.from(atob(text.replaceAll("-", "+").replaceAll("_", "/")), (c) => c.charCodeAt(0));
}

function isLocal([a, b]) {
  return a === 10 || (a === 172 && b >= 16 && b <= 31) || (a === 192 && b === 168);
}

/** Reads the console's code, given bare or as the whole link. Returns null for anything else. */
function readOffer(text) {
  try {
    const bytes = fromBase64Url(text.trim().split("#p=").pop());
    if (bytes.length !== 88 || bytes[0] !== VERSION || bytes[23] !== 4) return null;
    const ip = bytes.slice(17, 21);
    const port = bytes[21] * 256 + bytes[22];
    if (port !== 0 && !isLocal(ip)) return null;
    return {
      text: toBase64Url(bytes),
      secret: bytes.slice(1, 17),
      address: port === 0 ? null : `http://${ip.join(".")}:${port}`,
      publicKey: bytes.slice(23),
    };
  } catch {
    return null;
  }
}

/** This phone's push address, encrypted so that only the console that made the code can read it. */
async function makeAnswer(subscription) {
  const parts = [
    new Uint8Array(subscription.getKey("auth")),
    new Uint8Array(subscription.getKey("p256dh")),
    new TextEncoder().encode(subscription.endpoint),
  ];
  const plain = new Uint8Array(await new Blob(parts).arrayBuffer());
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const key = await crypto.subtle.importKey("raw", offer.secret, "AES-GCM", false, ["encrypt"]);
  const sealed = await crypto.subtle.encrypt({ name: "AES-GCM", iv, additionalData: PURPOSE }, key, plain);
  return toBase64Url(new Uint8Array([VERSION, ...iv, ...new Uint8Array(sealed)]));
}

/** The battery page on the console. Its key is made from the one-time secret on both sides. */
async function batteryPage() {
  if (!offer.address) return "";
  const key = await crypto.subtle.importKey("raw", offer.secret, { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  const made = await crypto.subtle.sign("HMAC", key, new TextEncoder().encode("better-notifier battery v1"));
  return `${offer.address}/battery?k=${toBase64Url(new Uint8Array(made).slice(0, 16))}`;
}

/** Kept on this phone only. Without storage the page works, just without "Check battery". */
function remember(link) {
  try {
    if (link) localStorage.setItem("battery", link);
    else localStorage.removeItem("battery");
  } catch {
    // Storage is switched off.
  }
}

function showCheck(paired) {
  let link = "";
  try {
    link = localStorage.getItem("battery") || "";
  } catch {
    // Storage is switched off.
  }
  document.querySelectorAll("[data-check]").forEach((box) => {
    box.hidden = !paired || !link;
    if (link) box.querySelector("a").href = link;
  });
}

function accept(text) {
  const read = readOffer(text);
  if (!read) return false;
  offer = read;
  show("allow");
  return true;
}

// ------------------------------------------------------------------- scanner

async function scan() {
  try {
    stream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: "environment" }, audio: false });
  } catch {
    say("The camera is not available. Allow it for this page, or paste the code instead.");
    return;
  }
  show("camera");
  const video = $("video");
  video.srcObject = stream;
  await video.play();
  const canvas = document.createElement("canvas");
  const context = canvas.getContext("2d", { willReadFrequently: true });
  const look = () => {
    if (!stream) return;
    if (video.videoWidth) {
      const scale = Math.min(1, 720 / Math.max(video.videoWidth, video.videoHeight));
      canvas.width = Math.round(video.videoWidth * scale);
      canvas.height = Math.round(video.videoHeight * scale);
      context.drawImage(video, 0, 0, canvas.width, canvas.height);
      const image = context.getImageData(0, 0, canvas.width, canvas.height);
      const found = jsQR(image.data, image.width, image.height, { inversionAttempts: "dontInvert" });
      if (found && found.data) {
        if (accept(found.data)) {
          stopCamera();
          return;
        }
        say("That is not a Better Notifier code.");
      }
    }
    setTimeout(look, 120);
  };
  look();
}

function stopCamera() {
  if (stream) stream.getTracks().forEach((track) => track.stop());
  stream = null;
  $("video").srcObject = null;
}

// ------------------------------------------------------------- notifications

async function allow() {
  const button = $("allow");
  button.disabled = true;
  try {
    // Asked first and directly from the tap, as iPhones require.
    const permission = await Notification.requestPermission();
    if (permission === "denied") return show("blocked");
    if (permission !== "granted") return say("Permission is needed to go on.");
    say("One moment...");
    // A subscription belongs to one console's key, so an older pairing has to go.
    const old = await worker.pushManager.getSubscription();
    if (old) await old.unsubscribe();
    remember("");
    const subscription = await worker.pushManager.subscribe({
      userVisibleOnly: true,
      applicationServerKey: offer.publicKey,
    });
    answer = await makeAnswer(subscription);
    remember(await batteryPage());
    show("send");
    $("send-direct").hidden = !offer.address;
    if (offer.address) {
      $("send").href = `${offer.address}/pair?d=${answer}`;
    } else {
      $("copy-text").textContent =
        "Copy this code, get it to the console, for example in a message to yourself, and choose PASTE CODE there. Only your console can read it.";
    }
  } catch (error) {
    say(`Notifications could not be turned on (${error.name}). Check your connection and try again.`);
  } finally {
    button.disabled = false;
  }
}

async function forget() {
  const old = await worker.pushManager.getSubscription();
  if (old) await old.unsubscribe();
  remember("");
  await home();
  say("Turned off. The console can no longer reach this phone.");
}

// --------------------------------------------------------------------- start

async function home() {
  offer = null;
  const paired = await worker.pushManager.getSubscription();
  $("forget").hidden = !paired;
  $("scan").classList.toggle("quiet", Boolean(paired));
  showCheck(Boolean(paired));
  $("scan-title").textContent = paired ? "Notifications are on" : "Pair with your console";
  $("scan-text").textContent = paired
    ? "To pair again or with another console, open PHONE in Better Notifier there and scan its code. This replaces the current pairing."
    : "On the console, open Better Notifier, go to PHONE and choose PAIR A PHONE. Then scan the code it shows.";
  show("scan");
}

async function start() {
  const given = location.hash.startsWith("#p=") ? location.hash : "";
  if (given) history.replaceState(null, "", location.pathname);

  const apple =
    /iPhone|iPad|iPod/.test(navigator.userAgent) ||
    (/Macintosh/.test(navigator.userAgent) && navigator.maxTouchPoints > 1);
  const installed = navigator.standalone === true || matchMedia("(display-mode: standalone)").matches;
  if (apple && !installed) {
    const read = readOffer(given);
    const button = document.querySelector("[data-copy-offer]");
    button.hidden = !read;
    if (read) button.onclick = () => copy(read.text);
    return show("install");
  }
  if (!("serviceWorker" in navigator) || !("PushManager" in window) || !("Notification" in window)) {
    return show("unsupported");
  }
  if (Notification.permission === "denied") return show("blocked");
  try {
    await navigator.serviceWorker.register("sw.js");
    worker = await navigator.serviceWorker.ready;
  } catch {
    return show("unsupported");
  }
  navigator.serviceWorker.addEventListener("message", (event) => {
    if (event.data === "push" && answer) {
      showCheck(true);
      show("done");
    }
  });
  await home();
  if (given && !accept(given)) say("This code is damaged. Show a new one on the console.");
}

$("scan").onclick = scan;
$("stop").onclick = () => {
  stopCamera();
  show("scan");
};
$("show-paste").onclick = () => {
  $("paste").hidden = false;
  $("paste-field").focus();
};
$("use-paste").onclick = () => {
  if (!accept($("paste-field").value)) say("That is not a Better Notifier code.");
};
$("allow").onclick = allow;
$("copy-answer").onclick = () => copy(answer);
$("forget").onclick = forget;
$("again").onclick = home;
start();
