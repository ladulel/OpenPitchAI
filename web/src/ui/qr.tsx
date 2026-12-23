// QR codes (SVG, offline) and a camera scanner (jsQR, loaded on demand; Safari has no BarcodeDetector).
import qrcode from 'qrcode-generator';
import { useEffect, useRef, useState } from 'preact/hooks';

export function QrCode({ text, size = 240, label }: { text: string; size?: number; label: string }) {
  const qr = qrcode(0, 'M');
  qr.addData(text, 'Byte');
  qr.make();
  const n = qr.getModuleCount();
  let d = '';
  for (let r = 0; r < n; r++) for (let c = 0; c < n; c++) if (qr.isDark(r, c)) d += `M${c} ${r}h1v1h-1z`;
  return (
    <div class="qr" style={{ width: size + 'px' }} role="img" aria-label={label}>
      <svg viewBox={`-1 -1 ${n + 2} ${n + 2}`} shape-rendering="crispEdges"><path d={d} fill="#0F172A" /></svg>
    </div>
  );
}

/** Live camera scan; calls onResult once with the decoded text. */
export function QrScanner({ onResult, onError }: { onResult: (text: string) => void; onError: (msg: string) => void }) {
  const video = useRef<HTMLVideoElement>(null);
  const [ready, setReady] = useState(false);
  useEffect(() => {
    let stream: MediaStream | null = null, raf = 0, done = false;
    const canvas = document.createElement('canvas');
    (async () => {
      if (!navigator.mediaDevices?.getUserMedia) { onError('This browser cannot use the camera here. Type the PIN or paste the link instead.'); return; }
      try {
        stream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: 'environment' }, audio: false });
      } catch {
        onError('Camera permission was not given. Type the PIN or paste the link instead.');
        return;
      }
      const v = video.current!;
      v.srcObject = stream;
      v.setAttribute('playsinline', 'true');
      await v.play().catch(() => {});
      setReady(true);
      const { default: jsQR } = await import('jsqr');
      const tick = () => {
        if (done) return;
        if (v.readyState >= 2 && v.videoWidth) {
          const w = Math.min(640, v.videoWidth), h = Math.round((v.videoHeight * w) / v.videoWidth);
          canvas.width = w; canvas.height = h;
          const c = canvas.getContext('2d', { willReadFrequently: true })!;
          c.drawImage(v, 0, 0, w, h);
          const img = c.getImageData(0, 0, w, h);
          const code = jsQR(img.data, w, h, { inversionAttempts: 'dontInvert' });
          if (code?.data) { done = true; onResult(code.data); return; }
        }
        raf = requestAnimationFrame(tick);
      };
      tick();
    })();
    return () => { done = true; cancelAnimationFrame(raf); stream?.getTracks().forEach((t) => t.stop()); };
  }, []);
  return (
    <div style={{ position: 'relative' }}>
      <video ref={video} class="scan-video" muted playsInline aria-label="Camera view for scanning a QR code" />
      {!ready && <p class="t-body-medium muted" style={{ position: 'absolute', inset: 0, display: 'grid', placeItems: 'center', color: '#fff' }}>Starting camera…</p>}
    </div>
  );
}
