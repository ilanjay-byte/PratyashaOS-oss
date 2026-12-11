export default function OrchBand({ dim }) {
  return (
    <>
      <div
        className="band__left"
        style={{ background: 'rgba(8,145,178,0.09)', borderLeftColor: '#0891B2', opacity: dim }}
      >
        <div className="band__left-title">Orchestration Engine</div>
        <div className="band__left-sub--mono">
          GatedRetrievalCoordinator → AgentRouter → SafetyEvaluator
        </div>
      </div>

      <div
        className="band__center"
        style={{ opacity: dim, display: 'flex', flexDirection: 'column', justifyContent: 'center' }}
      >
        <div className="orch-flow">
          <span className="orch-chip">Classify</span>
          <span style={{ color: '#22B8D8' }}>→</span>
          <span className="orch-chip">Route</span>
          <span style={{ color: '#22B8D8' }}>→</span>
          <span className="orch-chip--gate">Safety Gate</span>
          <span style={{ color: '#22B8D8' }}>→</span>
          <span className="orch-chip">Execute</span>
          <span style={{ color: '#22B8D8' }}>→</span>
          <span className="orch-chip">Synthesize</span>
        </div>
        <div className="orch-note">1.2s hard timeout · fail closed · clarify on timeout</div>
      </div>

      <div className="band__right" style={{ opacity: dim }}>
        <div className="band__right-label" style={{ color: '#22B8D8' }}>
          Data models
        </div>
        <div className="orch-models">
          <span className="pill-tag">TaskGraph</span>
          <span className="pill-tag">CapabilityTag</span>
          <span className="pill-tag">ToolSpec</span>
          <span className="pill-tag">ToolResult</span>
        </div>
      </div>
    </>
  );
}
