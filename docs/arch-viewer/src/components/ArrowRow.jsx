export default function ArrowRow({ items, dim }) {
  return (
    <div className={`arrow-row${items.length === 1 ? ' arrow-row--single' : ''}`} style={{ opacity: dim }}>
      {items.map((item, i) => (
        <span key={i} style={{ color: item.color }}>
          {item.text}
        </span>
      ))}
    </div>
  );
}
