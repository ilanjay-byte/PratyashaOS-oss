export default function Band({
  id,
  label,
  labelBg,
  labelBorder,
  labelColor,
  labelSize,
  labelTracking,
  ringColor,
  height,
  dim,
  active,
  onClick,
  children,
}) {
  return (
    <div
      className="band"
      onClick={onClick}
      style={{
        height,
        boxShadow: active ? `0 0 0 2px ${ringColor}` : 'none',
      }}
    >
      <div
        className="band__label mono"
        style={{
          background: labelBg,
          borderColor: labelBorder,
          color: labelColor,
          fontSize: labelSize,
          letterSpacing: labelTracking,
          opacity: dim,
        }}
      >
        {label}
      </div>
      <div className="band__content">{children}</div>
    </div>
  );
}
