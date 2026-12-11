import { INVARIANTS } from '../data';

export default function Invariants() {
  return (
    <div className="stack__invariants">
      {INVARIANTS.map((text, i) => (
        <div className="invariant" key={i}>
          <span className="invariant__num">{i + 1}</span>
          <span className="invariant__text">{text}</span>
        </div>
      ))}
    </div>
  );
}
