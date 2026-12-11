import { useState } from 'react';
import './LayerStack.css';
import Band from './Band';
import UIBand from './UIBand';
import OrchBand from './OrchBand';
import AIBand from './AIBand';
import NativeBand from './NativeBand';
import HWBand from './HWBand';
import ArrowRow from './ArrowRow';
import PhaseSidebar from './PhaseSidebar';
import Invariants from './Invariants';
import BandOverlay from './BandOverlay';

export default function LayerStack() {
  const [band, setBand] = useState(null);
  const [phase, setPhase] = useState(null);

  const togglePhase = (p) => setPhase((cur) => (cur === p ? null : p));

  // phase 1 = current/main content; selecting phase 2 or 3 dims the main stack
  const mainDim = phase && phase !== 1 ? 0.28 : 1;
  // the UI band's "Phase 2 +" block lights up specifically when phase 2 is selected
  const futureDim = phase === 2 ? 1 : phase ? 0.22 : 0.4;

  return (
    <div className="stack">
      <div className="stack__header">
        <div className="stack__kicker">AgentOS&nbsp;&nbsp;·&nbsp;&nbsp;Complete Architecture&nbsp;&nbsp;·&nbsp;&nbsp;Phase 1</div>
        <div className="stack__title">Five layers. One intent. Fully offline.</div>
      </div>

      <div className="stack__body">
        <div className="stack__bands">
          <Band
            id="ui"
            label="UI"
            labelBg="rgba(124,58,237,0.16)"
            labelBorder="rgba(124,58,237,0.45)"
            labelColor="#9B6BF0"
            labelSize={10}
            labelTracking="3px"
            ringColor="#7C3AED"
            height={132}
            dim={mainDim}
            active={band === 'ui'}
            onClick={() => setBand('ui')}
          >
            <UIBand dim={mainDim} futureDim={futureDim} />
          </Band>

          <ArrowRow
            dim={mainDim}
            items={[
              { text: '↓ Intent submitted', color: '#00C2CB' },
              { text: 'OutputCard returned ↑', color: '#00C2CB' },
            ]}
          />

          <Band
            id="orch"
            label="ORCH"
            labelBg="rgba(8,145,178,0.16)"
            labelBorder="rgba(8,145,178,0.5)"
            labelColor="#22B8D8"
            labelSize={10}
            labelTracking="3px"
            ringColor="#0891B2"
            height={150}
            dim={mainDim}
            active={band === 'orch'}
            onClick={() => setBand('orch')}
          >
            <OrchBand dim={mainDim} />
          </Band>

          <ArrowRow
            dim={mainDim}
            items={[
              { text: '↓ classifyIntent() / embed()', color: '#0D9488' },
              { text: 'ToolExecutorRegistry.invoke() ↓', color: '#8892B0' },
            ]}
          />

          <Band
            id="ai"
            label="AI"
            labelBg="rgba(13,148,136,0.18)"
            labelBorder="rgba(13,148,136,0.5)"
            labelColor="#14B8A6"
            labelSize={10}
            labelTracking="3px"
            ringColor="#0D9488"
            height={132}
            dim={mainDim}
            active={band === 'ai'}
            onClick={() => setBand('ai')}
          >
            <AIBand dim={mainDim} />
          </Band>

          <ArrowRow
            dim={mainDim}
            items={[
              { text: '↓ llama.cpp → cpu0+cpu1 pinned', color: '#00C2CB' },
              { text: 'ONNX → NNAPI → APU ↓', color: '#9B6BF0' },
            ]}
          />

          <Band
            id="native"
            label="NATIVE"
            labelBg="rgba(55,65,81,0.4)"
            labelBorder="#4b5563"
            labelColor="#9aa6b8"
            labelSize={9}
            labelTracking="2px"
            ringColor="#6b7280"
            height={150}
            dim={mainDim}
            active={band === 'native'}
            onClick={() => setBand('native')}
          >
            <NativeBand dim={mainDim} />
          </Band>

          <ArrowRow dim={mainDim} items={[{ text: '↓ Android APIs → HAL → hardware', color: '#8892B0' }]} />

          <Band
            id="hw"
            label="HW"
            labelBg="rgba(31,41,55,0.6)"
            labelBorder="#374151"
            labelColor="#8892B0"
            labelSize={10}
            labelTracking="3px"
            ringColor="#4b5563"
            height={98}
            dim={mainDim}
            active={band === 'hw'}
            onClick={() => setBand('hw')}
          >
            <HWBand dim={mainDim} />
          </Band>
        </div>

        <PhaseSidebar activePhase={phase} onTogglePhase={togglePhase} />
      </div>

      <Invariants />

      <BandOverlay bandKey={band} onClose={() => setBand(null)} />
    </div>
  );
}
