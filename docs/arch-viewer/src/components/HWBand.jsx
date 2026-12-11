import { HW_BLOCKS } from '../data';

export default function HWBand({ dim }) {
  return (
    <>
      <div
        className="band__left"
        style={{
          background: 'rgba(31,41,55,0.35)',
          borderLeftColor: '#1F2937',
          opacity: dim,
          display: 'flex',
          flexDirection: 'column',
          justifyContent: 'center',
        }}
      >
        <div className="hw-left-title">Samsung M53 5G</div>
        <div className="hw-left-sub">Dimensity 900 (6nm)</div>
      </div>

      <div className="band__center" style={{ padding: '11px 12px', opacity: dim }}>
        <div className="hw-blocks">
          {HW_BLOCKS.map((b) => (
            <div key={b.name} className="hw-block" style={{ border: `1px solid ${b.border}` }}>
              <div className="hw-block-name" style={{ color: b.color }}>
                {b.name}
              </div>
              <div className="hw-block-sub">{b.sub}</div>
            </div>
          ))}
        </div>
      </div>

      <div
        className="band__right"
        style={{ padding: '10px 12px', opacity: dim, display: 'flex', flexDirection: 'column', justifyContent: 'center' }}
      >
        <div className="hw-mem">
          6/8 GB LPDDR4X
          <br />
          128/256 GB UFS 2.1
        </div>
        <div className="hw-os-note">LineageOS 22.1 · Magisk root · NNAPI NeuroPilot intact</div>
      </div>
    </>
  );
}
