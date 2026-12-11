import { BAND_META } from '../data';

export default function BandOverlay({ bandKey, onClose }) {
  if (!bandKey) return null;
  const b = BAND_META[bandKey];

  return (
    <div className="overlay" onClick={onClose}>
      <div
        className="overlay__card"
        onClick={(e) => e.stopPropagation()}
        style={{ borderColor: `${b.accent}88`, boxShadow: `0 24px 70px -18px rgba(0,0,0,0.8), 0 0 40px -18px ${b.accent}` }}
      >
        <div className="overlay__head">
          <div>
            <div className="overlay__kicker" style={{ color: b.accent }}>
              {b.kicker}
            </div>
            <div className="overlay__title">{b.title}</div>
          </div>
          <button className="overlay__close" onClick={onClose} aria-label="Close">
            ✕
          </button>
        </div>

        <div className="overlay__desc">{b.desc}</div>

        {b.links.length ? (
          <div className="overlay__links">
            <div className="overlay__links-label">Detailed diagrams</div>
            <div className="overlay__link-list">
              {b.links.map(([title], i) => (
                <div key={i} className="overlay__link" style={{ borderColor: `${b.accent}55` }}>
                  <span className="overlay__link-title">{title}</span>
                  <span className="overlay__link-arrow" style={{ color: b.accent }}>
                    →
                  </span>
                </div>
              ))}
            </div>
          </div>
        ) : (
          <div className="overlay__foundation-note">Foundation layer — no sub-diagram; details above.</div>
        )}
      </div>
    </div>
  );
}
