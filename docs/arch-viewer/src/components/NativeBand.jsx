import { NATIVE_TOOL_ROWS, TOOL_VARIANTS, SENSOR_FEEDS } from '../data';

export default function NativeBand({ dim }) {
  return (
    <>
      <div
        className="band__left"
        style={{ background: 'rgba(55,65,81,0.18)', borderLeftColor: '#374151', opacity: dim }}
      >
        <div className="band__left-title">Native Capabilities</div>
        <div className="band__left-sub--mono">12 tool executors + SensorFusionService</div>
      </div>

      <div className="band__center" style={{ padding: '10px 13px', opacity: dim }}>
        <div className="native-tool-rows">
          {NATIVE_TOOL_ROWS.map((row, i) => (
            <div className="native-tool-row" key={i} style={{ flexWrap: row.wrap ? 'wrap' : 'nowrap' }}>
              {row.tools.map(([tool, variant]) => {
                const v = TOOL_VARIANTS[variant];
                return (
                  <span
                    key={tool}
                    className="native-tool-pill"
                    style={{ color: v.color, background: v.bg, border: `1px solid ${v.border}` }}
                  >
                    {tool}
                  </span>
                );
              })}
            </div>
          ))}
        </div>
      </div>

      <div className="band__right" style={{ padding: '10px 12px', opacity: dim }}>
        <div className="band__right-label" style={{ color: '#00C2CB' }}>
          Sensor feeds
        </div>
        <div className="native-sensors">
          {SENSOR_FEEDS.map(([source, field], i) => (
            <span key={source}>
              {source} <span style={{ color: '#00C2CB' }}>→</span> {field}
              {i < SENSOR_FEEDS.length - 1 && <br />}
            </span>
          ))}
        </div>
      </div>
    </>
  );
}
