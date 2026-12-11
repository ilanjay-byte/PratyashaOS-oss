import { PHASES } from '../data';

function phaseStyle(phaseId, accent, activePhase) {
  const on = activePhase === phaseId;
  return {
    background: on ? 'rgba(0,194,203,0.06)' : '#0D1B2A',
    borderColor: on ? accent : '#1A2E4A',
    boxShadow: on ? `0 0 22px -6px ${accent}` : 'none',
    opacity: activePhase && !on ? 0.4 : 1,
  };
}

export default function PhaseSidebar({ activePhase, onTogglePhase }) {
  return (
    <div className="stack__sidebar">
      {PHASES.map((phase) => (
        <div
          key={phase.id}
          className="phase-card"
          onClick={() => onTogglePhase(phase.id)}
          style={phaseStyle(phase.id, phase.accent, activePhase)}
        >
          <div className="phase-card__kicker" style={{ color: phase.accent }}>
            {phase.kicker}
          </div>
          <div className="phase-card__title">{phase.title}</div>
          <div className="phase-card__body">
            {phase.body.map((line, i) => (
              <span key={i}>
                {line}
                {i < phase.body.length - 1 && <br />}
              </span>
            ))}
          </div>
        </div>
      ))}
    </div>
  );
}
