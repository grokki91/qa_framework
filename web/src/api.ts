export type CheckType = 'EVIDENCE' | 'FLAG' | 'ANSWER' | 'AUTOTEST'
export type ChallengeStatus = 'NEW' | 'IN_PROGRESS' | 'SOLVED' | 'GAVE_UP'
export type LabMode = 'CLEAN' | 'FREE' | 'CHALLENGE' | 'HUNT' | 'TEST_RUN' | 'EXAM'

export type Section = 'REST' | 'MESSAGING' | 'PROTOCOLS' | 'REALTIME' | 'MOBILE' | 'RESILIENCE' | 'SECURITY' | 'DATABASE' | 'OBSERVABILITY' | 'FLAKY'

export interface Links {
  storefront: string
  shop: string
  delivery: string
  kafkaConsole: string
  rabbitConsole: string
  kafka: string
  rabbit: string
  grpc: string
  postgres: string
  toxiproxy: string
  prometheus: string
  grafana: string
  jaeger: string
}

export interface Stand {
  mode: LabMode
  ref: string | null
  title: string
  faultIds: string[] | null
  links: Links
  unavailable: string[]
  brokenLinks: string[]
}

export interface Fault {
  section: Section
  id: string
  area: string
  requirement: string
  title: string
  explanation: string
}

export interface ChallengeSummary {
  id: string
  section: Section
  level: number
  title: string
  summary: string
  tags: string[]
  points: number
  checkType: CheckType
  status: ChallengeStatus
  score: number
  active: boolean
}

export interface Challenge {
  summary: ChallengeSummary
  story: string
  goal: string
  hintsTotal: number
  hints: string[]
  /** null — обычная команда стартового проекта. */
  command: string | null
  breakdown: { solution: string; faults: Fault[] } | null
}

export interface RequirementArea {
  section: Section
  area: string
  items: { id: string; text: string }[]
}

export interface Hunt {
  id: number
  status: 'ACTIVE' | 'FINISHED' | 'ABANDONED'
  total: number
  found: number
  falseReports: number
  reports: { requirementId: string; correct: boolean; createdAt: string }[]
  startedAt: string
  finishedAt: string | null
  faults: { fault: Fault; found: boolean }[] | null
}

export interface TestRun {
  id: number
  challengeId: string | null
  examId: number | null
  status: 'RUNNING' | 'COMPLETED' | 'INVALID' | 'ABORTED'
  message: string
  killed: number
  total: number
  variants: {
    label: string
    baseline: boolean
    area: string | null
    testsFailed: boolean | null
    seconds: number | null
    fault: Fault | null
  }[]
  startedAt: string
  finishedAt: string | null
}

export interface Exam {
  id: number
  status: 'HUNTING' | 'TESTING' | 'FINISHED' | 'ABANDONED'
  hidden: number
  reports: string[]
  startedAt: string
  expiresAt: string
  finishedAt: string | null
  result: {
    score: number
    passed: boolean
    huntScore: number
    testScore: number
    faults: { fault: Fault; found: boolean }[]
    falseReports: string[]
    testRun: TestRun | null
  } | null
}

async function request<T>(method: string, path: string, body?: unknown): Promise<T> {
  let response: Response
  try {
    response = await fetch(`/api${path}`, {
      method,
      headers: body === undefined ? {} : { 'Content-Type': 'application/json' },
      body: body === undefined ? undefined : JSON.stringify(body),
    })
  } catch {
    throw new Error('Тренажёр не отвечает. Проверьте, что контейнеры запущены.')
  }
  if (!response.ok) {
    const problem = await response.json().catch(() => null)
    throw new Error(problem?.detail ?? `Тренажёр ответил ошибкой ${response.status}.`)
  }
  return response.status === 204 ? (undefined as T) : response.json()
}

const get = <T>(path: string) => request<T>('GET', path)
const post = <T>(path: string, body?: unknown) => request<T>('POST', path, body)

export const api = {
  stand: () => get<Stand>('/stand'),
  clean: () => post<Stand>('/stand/clean'),
  resetData: () => post<void>('/stand/reset-data'),

  requirements: () => get<RequirementArea[]>('/requirements'),
  faults: () => get<Fault[]>('/faults'),
  selectFaults: (faultIds: string[]) => request<Stand>('PUT', '/faults', { faultIds }),

  challenges: () => get<ChallengeSummary[]>('/challenges'),
  challenge: (id: string) => get<Challenge>(`/challenges/${id}`),
  startChallenge: (id: string) => post<Challenge>(`/challenges/${id}/start`),
  hint: (id: string) => post<Challenge>(`/challenges/${id}/hint`),
  giveUp: (id: string) => post<Challenge>(`/challenges/${id}/give-up`),
  answer: (id: string, answer: string) => post<{ correct: boolean }>(`/challenges/${id}/answer`, { answer }),
  resetProgress: () => post<void>('/challenges/reset-progress'),

  hunts: () => get<Hunt[]>('/hunts'),
  startHunt: (count: number, section: Section | null) => post<Hunt>('/hunts', { count, section }),
  report: (id: number, requirementId: string) => post<Hunt>(`/hunts/${id}/reports`, { requirementId }),
  finishHunt: (id: number) => post<Hunt>(`/hunts/${id}/finish`),

  testRuns: () => get<TestRun[]>('/test-runs'),

  exams: () => get<Exam[]>('/exams'),
  startExam: () => post<Exam>('/exams'),
  examReport: (id: number, requirementId: string, violated: boolean) =>
    request<Exam>(violated ? 'PUT' : 'DELETE', `/exams/${id}/reports/${requirementId}`),
  finishExamHunt: (id: number) => post<Exam>(`/exams/${id}/finish-hunt`),
  finishExam: (id: number) => post<Exam>(`/exams/${id}/finish`),
}
