export default function AIBand({ dim }) {
  return (
    <>
      <div
        className="band__left"
        style={{ background: 'rgba(13,148,136,0.1)', borderLeftColor: '#0D9488', opacity: dim }}
      >
        <div className="band__left-title">On-Device AI Runtime</div>
        <div className="band__left-sub--mono" style={{ fontSize: 9 }}>
          llama.cpp JNI (A78) + ONNX Runtime NNAPI (APU 3.0)
        </div>
      </div>

      <div className="band__center" style={{ opacity: dim }}>
        <div className="ai-center">
          <div className="ai-silicon-box" style={{ border: '1px solid rgba(0,194,203,0.4)' }}>
            <div className="ai-silicon-label" style={{ color: '#00C2CB' }}>
              CPU — A78
            </div>
            <div className="ai-silicon-models">Gemma 3 270M · Qwen 0.5B</div>
          </div>
          <span className="ai-parallel-mark">∥</span>
          <div className="ai-silicon-box" style={{ border: '1px solid rgba(124,58,237,0.4)' }}>
            <div className="ai-silicon-label" style={{ color: '#9B6BF0' }}>
              APU — NeuroPilot
            </div>
            <div className="ai-silicon-models">Whisper · Piper · MiniLM</div>
          </div>
        </div>
      </div>

      <div className="band__right" style={{ opacity: dim }}>
        <div className="ai-badges">
          <span
            className="ai-badge"
            style={{ color: '#64FFDA', background: 'rgba(100,255,218,0.08)', border: '1px solid rgba(100,255,218,0.3)' }}
          >
            No cloud
          </span>
          <span
            className="ai-badge"
            style={{ color: '#00C2CB', background: 'rgba(0,194,203,0.08)', border: '1px solid rgba(0,194,203,0.3)' }}
          >
            ≤ 453 MB resident
          </span>
          <span
            className="ai-badge"
            style={{ color: '#FFB347', background: 'rgba(255,179,71,0.08)', border: '1px solid rgba(255,179,71,0.3)' }}
          >
            GBNF constrained
          </span>
        </div>
      </div>
    </>
  );
}
