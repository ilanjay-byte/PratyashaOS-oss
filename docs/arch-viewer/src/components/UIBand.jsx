export default function UIBand({ dim, futureDim }) {
  return (
    <>
      <div
        className="band__left"
        style={{ background: 'rgba(124,58,237,0.09)', borderLeftColor: '#7C3AED', opacity: dim }}
      >
        <div className="band__left-title">UI Surface</div>
        <div className="band__left-sub">Jetpack Compose — intent bar, output renderer, confirm gates</div>
        <div className="ui-pills">
          <span className="pill-tag">IntentBar</span>
          <span className="pill-tag">OutputSurface</span>
          <span className="pill-tag">ConfirmSheet</span>
          <span className="pill-tag">MediaPlayer</span>
        </div>
      </div>

      <div className="band__center" style={{ opacity: dim }}>
        <div className="ui-flows">
          <div className="ui-flow-row">
            <span className="ui-flow-chip">Text</span>
            <span className="ui-flow-arrow">→</span>
            <span className="ui-flow-step">AgentShell</span>
            <span className="ui-flow-arrow">→</span>
            <span className="ui-flow-chip--out">Card</span>
          </div>
          <div className="ui-flow-row">
            <span className="ui-flow-chip">Voice</span>
            <span style={{ color: '#9B6BF0' }}>→ STT</span>
            <span className="ui-flow-arrow">→</span>
            <span className="ui-flow-step">AgentShell</span>
            <span className="ui-flow-arrow">→</span>
            <span className="ui-flow-chip--out">Card + TTS</span>
          </div>
          <div className="ui-flow-row">
            <span className="ui-flow-chip">Media</span>
            <span className="ui-flow-arrow">→</span>
            <span className="ui-flow-step">MediaController</span>
            <span className="ui-flow-arrow">→</span>
            <span className="ui-flow-chip--out">Player</span>
          </div>
        </div>
      </div>

      <div className="band__right" style={{ opacity: futureDim }}>
        <div className="band__right-label" style={{ color: '#FFB347' }}>
          Phase 2 +
        </div>
        <div className="phase2-list">
          <span className="phase2-tag">ActivityLog</span>
          <span className="phase2-tag">ProactiveSurface</span>
          <span className="phase2-tag">NotificationLayer</span>
        </div>
      </div>
    </>
  );
}
