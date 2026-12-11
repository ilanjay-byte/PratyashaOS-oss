export const BAND_META = {
  ui: {
    title: 'UI Surface',
    accent: '#7C3AED',
    kicker: 'UI SURFACE · JETPACK COMPOSE',
    desc: 'The Compose front end: the intent bar captures text or voice, the output surface renders typed cards, confirm sheets gate risky actions, and the media player runs background playback.',
    links: [
      ['Intent bar + output surface', 'AgentOS UI Surface.dc.html'],
      ['Confirmation gates + feedback', 'AgentOS Confirm Gates.dc.html'],
      ['Media player', 'AgentOS Media Player.dc.html'],
    ],
  },
  orch: {
    title: 'Orchestration Engine',
    accent: '#22B8DF',
    kicker: 'ORCHESTRATION LAYER',
    desc: 'Turns an utterance into action: concurrent classification, capability routing, a safety gate, tool execution, and result synthesis — all under a 1.2s fail-closed timeout. Backed by the capability-aligned context database.',
    links: [
      ['Intent resolution pipeline', 'AgentOS Orchestration.dc.html'],
      ['Context database schema', 'AgentOS Context DB.dc.html'],
    ],
  },
  ai: {
    title: 'On-Device AI Runtime',
    accent: '#14B8A6',
    kicker: 'AI RUNTIME LAYER',
    desc: 'Five specialist models across two silicon paths: the LLMs on the A78 big cores via llama.cpp, and STT / TTS / embeddings on the APU via ONNX NNAPI — running in parallel with zero contention, ≤ 453 MB resident.',
    links: [
      ['Model portfolio', 'AgentOS AI Runtime.dc.html'],
      ['Inference pipeline + ModelManager', 'AgentOS AI Runtime Pipeline.dc.html'],
    ],
  },
  native: {
    title: 'Native Capabilities',
    accent: '#9aa6b8',
    kicker: 'NATIVE CAPABILITIES LAYER',
    desc: '12 tool executors mapped to Android APIs, plus the SensorFusionService that feeds AgentContext at 1Hz. ToolSpec metadata is always kept separate from ToolExecutor execution.',
    links: [
      ['Tool registry + executors', 'AgentOS Tool Registry.dc.html'],
      ['Sensor integration layer', 'AgentOS Sensor Layer.dc.html'],
    ],
  },
  hw: {
    title: 'Samsung M53 5G — Hardware',
    accent: '#8892B0',
    kicker: 'HARDWARE LAYER',
    desc: 'Dimensity 900 (6nm): 2× A78 for LLM inference, 6× A55 for I/O and tools, APU 3.0 for AI models, Mali-G68 as Vulkan fallback. 6/8 GB LPDDR4X, UFS 2.1, running LineageOS 22.1 with NNAPI NeuroPilot intact.',
    links: [],
  },
};

export const TOOL_VARIANTS = {
  teal: { color: '#00C2CB', bg: 'rgba(0,194,203,0.1)', border: 'rgba(0,194,203,0.35)' },
  cyan: { color: '#64FFDA', bg: 'rgba(100,255,218,0.1)', border: 'rgba(100,255,218,0.35)' },
  amber: { color: '#FFB347', bg: 'rgba(255,179,71,0.1)', border: 'rgba(255,179,71,0.35)' },
  violet: { color: '#9B6BF0', bg: 'rgba(124,58,237,0.12)', border: 'rgba(124,58,237,0.4)' },
};

export const NATIVE_TOOL_ROWS = [
  {
    wrap: false,
    tools: [
      ['make_call', 'teal'],
      ['send_sms', 'teal'],
      ['read_contacts', 'teal'],
    ],
  },
  {
    wrap: false,
    tools: [
      ['calendar_read', 'cyan'],
      ['calendar_write', 'cyan'],
      ['set_alarm', 'amber'],
      ['cancel_alarm', 'amber'],
    ],
  },
  {
    wrap: true,
    tools: [
      ['read_notifications', 'violet'],
      ['get_location', 'violet'],
      ['camera_ocr', 'violet'],
      ['summarize_text', 'violet'],
      ['memory_search', 'violet'],
    ],
  },
];

export const SENSOR_FEEDS = [
  ['Accel+Gyro', 'ActivityState'],
  ['GPS', 'LocationContext'],
  ['Light', 'LightCondition'],
  ['Proximity', 'deviceInPocket'],
  ['Baro', 'altitudeM'],
];

export const HW_BLOCKS = [
  { name: '2× A78', sub: '2.4GHz · LLM', border: 'rgba(0,194,203,0.35)', color: '#00C2CB' },
  { name: '6× A55', sub: '2.0GHz · I/O', border: '#374151', color: '#CCD6F6' },
  { name: 'APU 3.0', sub: 'AI models', border: 'rgba(124,58,237,0.4)', color: '#9B6BF0' },
  { name: 'Mali-G68', sub: 'Vulkan', border: '#374151', color: '#CCD6F6' },
];

export const INVARIANTS = [
  'Local-only inference — zero cloud calls',
  'Fail-closed routing — no gaps filled by guessing',
  'Source-tagged data — confidence always explicit',
  'Append-only history — state tables are projections',
  'ToolSpec ≠ ToolExecutor — testability boundary held',
];

export const PHASES = [
  {
    id: 1,
    accent: '#00C2CB',
    kicker: 'Phase 1 · current',
    title: '8 weeks · M53 5G',
    body: ['All 5 layers designed', 'Offline · local LLMs'],
  },
  {
    id: 2,
    accent: '#FFB347',
    kicker: 'Phase 2 · upcoming',
    title: '16 weeks · +Pixel 8',
    body: ['External APIs · Vision', 'Activity log · Streaming'],
  },
  {
    id: 3,
    accent: '#8892B0',
    kicker: 'Phase 3 · future',
    title: '24 weeks · Pixel 9 Pro',
    body: ['Gemma 4 E2B · B2B', 'Federated LoRA · OTA'],
  },
];
