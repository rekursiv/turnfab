import { computed, createApp, nextTick, onMounted, ref } from 'vue'
import MarkdownRender from 'markstream-vue'
import { useStickToBottom } from 'markstream-vue/utils'
import 'markstream-vue/index.css'
import 'katex/dist/katex.min.css'
import { escapeCurrencyDollars } from './currency-guard'
import { AST_CASES, SAMPLES, type Sample } from './dev-samples'

//
// Bridge between the JavaFX side and the Vue app.
// The Java view (MarkstreamView) drives this page through
// window.executeScript calls to the functions exposed on window below.
//
// Sticky-bottom auto-scroll uses the library's useStickToBottom composable:
// the page follows new content while "pinned" to the bottom, stops following
// when the user scrolls up (wheel, touch, keyboard, or scrollbar), and
// resumes when the user scrolls back near the bottom.
//

declare global {
  interface Window {
    msAppend: (chunk: string) => void
    msComplete: () => void
    msReset: () => void
    msLoad: (text: string) => void
    msSetTheme: (theme: string) => void
    msBeginTurn: (turn?: number) => void
    msLoadHistory: (text: string, nextTurn: number) => void
    msFind: (query: string) => number
    msFindStep: (direction: number) => number
    msFindClear: () => void
  }
}

const app = createApp({
  components: { MarkdownRender },
  setup() {
    const content = ref('')
    // :final - the parser treats the document as complete (history loaded or
    // stream finished) instead of leaving trailing constructs in a loading state.
    const finalDoc = ref(false)
    // :smooth-streaming - paces visible output while a stream is in flight;
    // disabled for already-complete content, which should render immediately.
    const smoothStreaming = ref<boolean | 'auto'>('auto')
    let streaming = false

    // What the renderer actually sees: `content` stays the model's own words
    // (that string is what the Java side mirrors into saved .md files), while
    // this view hides the dollars that would otherwise be read as TeX delimiters.
    //
    // `?raw=1` (dev only) switches the guard off, so the same text can be shown
    // both ways and compared. It exists because a clean render proves nothing
    // about the renderer once the guard is in front of it.
    const rawMode = import.meta.env.DEV
      && typeof window !== 'undefined'
      && new URLSearchParams(window.location.search).has('raw')
    if (rawMode) {
      console.warn('[markstream] raw mode: currency guard is OFF')
    }
    const displayContent = computed(() =>
      rawMode ? content.value : escapeCurrencyDollars(content.value))

    // --- code block surface knobs -------------------------------------------
    // Nested-scroll fix: a <pre> captures the mouse wheel only while its own
    // scroll port can move. The library default (500px max-height) turns every
    // long block into a nested scroller that eats the wheel until it hits its
    // own end; CodeBlockOptions.maxHeight must be a positive finite number, so
    // "no limit" means a value no real block will ever reach. The same option
    // is honored by both code surfaces (enhanced and pre).

    // Line numbers are the expensive part of the pre surface: with numbers and
    // wrap the renderer gives every logical line its own <span> so the gutter
    // stays aligned across wrapped rows (PreCodeNode.wrapsPlainCodeLines).
    // Without numbers the block collapses to a single text node, so a 100-line
    // fence costs 1 element instead of 100. Dropping the gutter also moves code
    // about 5ch to the left, which is what a transcript wants anyway.
    const codeBlockOptions = { maxHeight: 8192, disableLineNumbers: true }
    // Toggle knob: adds .hide-code-headers to the wrapper div; the CSS rule in
    // markstream-view.html hides the shell header (icon + title + copy bar).
    // Headers stay ON by default.
    const showCodeHeaders = ref(true)

    // #app is the scroll container (see markstream-view.html): element
    // 'scroll' events are reliable here, unlike document-viewport scroll
    // events in this WebView.
    const scrollRoot = ref<HTMLElement | null>(document.getElementById('app'))
    const contentRoot = ref<HTMLElement | null>(null)
    // threshold: how close to the bottom (px) still counts as "pinned".
    // Doubles as the tolerance for re-sticking when scrolling back down,
    // and the distance you must scroll up past to break away.
    const stick = useStickToBottom(scrollRoot, contentRoot, { threshold: 10 })

    function enterStreaming() {
      if (streaming) {
        return
      }
      streaming = true
      finalDoc.value = false
      smoothStreaming.value = true
    }

    function exitStreaming() {
      if (!streaming) {
        return
      }
      streaming = false
      finalDoc.value = true
      smoothStreaming.value = false
    }

    // Details blocks are turn-tagged in the markdown, but whether one is open is
    // page UI state: current-turn details open, history stays closed. This keeps
    // the saved `.md` file neutral instead of storing `open` on every old block.
    let currentTurn = 1
    let historyMode = true
    let detailsRoot: HTMLElement | null = document.getElementById('app')
    let detailsObserver: MutationObserver | undefined
    let applyingDetails = false
    let detailsSyncQueued = false

    function ensureDetailsObserver() {
      if (!detailsRoot) {
        detailsRoot = document.getElementById('app')
      }
      if (detailsObserver || !detailsRoot) {
        return
      }
      detailsObserver = new MutationObserver(scheduleDetailsSync)
      detailsObserver.observe(detailsRoot, {
        childList: true,
        subtree: true,
        attributes: true,
        attributeFilter: ['open'],
      })
      detailsRoot.addEventListener('toggle', onDetailsToggle, true)
    }

    function onDetailsToggle(event: Event) {
      if (applyingDetails) {
        return
      }
      const d = event.target
      if (!(d instanceof HTMLDetailsElement)) {
        return
      }
      // Remember the active turn. Stale manual state is cleared when the turn
      // changes, but this lets the user inspect older turns while idle without
      // the observer fighting them immediately.
      d.dataset.userManaged = '1'
      d.dataset.userTurn = String(currentTurn)
    }

    function clearStaleUserDetails() {
      if (!detailsRoot) {
        return
      }
      const turn = String(currentTurn)
      for (const d of detailsRoot.querySelectorAll<HTMLDetailsElement>('details')) {
        if (d.dataset.userManaged && d.dataset.turn !== turn) {
          delete d.dataset.userManaged
          delete d.dataset.userTurn
        }
      }
    }

    function applyDetails() {
      if (!detailsRoot) {
        detailsRoot = document.getElementById('app')
      }
      if (!detailsRoot) {
        return
      }
      ensureDetailsObserver()
      if (applyingDetails) {
        return
      }
      applyingDetails = true
      try {
        detailsObserver?.takeRecords()
        for (const d of detailsRoot.querySelectorAll<HTMLDetailsElement>('details')) {
          if (!d.dataset.turn) {
            d.dataset.turn = String(historyMode ? currentTurn - 1 : currentTurn)
          }
          if (d.dataset.userManaged) {
            if (Number(d.dataset.userTurn ?? '') === currentTurn) {
              continue
            }
            delete d.dataset.userManaged
            delete d.dataset.userTurn
          }
          const shouldOpen = !historyMode && Number(d.dataset.turn) === currentTurn
          if (d.open !== shouldOpen) {
            d.open = shouldOpen
          }
        }
      } finally {
        applyingDetails = false
      }
    }

    function scheduleDetailsSync() {
      ensureDetailsObserver()
      if (detailsSyncQueued) {
        return
      }
      detailsSyncQueued = true
      queueMicrotask(() => {
        detailsSyncQueued = false
        applyDetails()
      })
    }

    window.msBeginTurn = (turn?: number) => {
      const next = turn === undefined ? currentTurn + 1 : Number(turn)
      currentTurn = Number.isFinite(next) ? next : currentTurn
      historyMode = false
      ensureDetailsObserver()
      clearStaleUserDetails()
      applyDetails()
    }

    window.msLoadHistory = (text: string, nextTurn: number) => {
      currentTurn = Number.isFinite(nextTurn) ? nextTurn : Number.MAX_SAFE_INTEGER
      historyMode = true
      streaming = false
      content.value = text
      finalDoc.value = true
      smoothStreaming.value = false
      ensureDetailsObserver()
      nextTick(() => {
        applyDetails()
        stick.bottomPinned.value = true
        stick.scrollToBottom()
      })
    }

    window.msSetTheme = (theme: string) => {
      document.documentElement.classList.toggle('dark', theme === 'dark')
    }

    window.msAppend = (chunk: string) => {
      if (chunk.length === 0) {
        return
      }
      if (!Number.isFinite(currentTurn) || currentTurn <= 0) {
        currentTurn = 1
      }
      historyMode = false
      enterStreaming()
      content.value += chunk
      // Wait for this render pass, then follow; later paced frames are picked
      // up by the composable's ResizeObserver on the content root.
      nextTick(() => {
        scheduleDetailsSync()
        stick.scheduleScrollToBottom()
      })
    }

    window.msComplete = () => {
      exitStreaming()
      nextTick(() => {
        scheduleDetailsSync()
        stick.scheduleScrollToBottom()
      })
    }

    window.msReset = () => {
      streaming = false
      content.value = ''
      finalDoc.value = false
      smoothStreaming.value = 'auto'
      currentTurn = 1
      historyMode = true
      ensureDetailsObserver()
      nextTick(() => {
        applyDetails()
        // A fresh stream starts pinned: follow from the top.
        stick.bottomPinned.value = true
        stick.scrollToBottom()
      })
    }

    window.msLoad = (text: string) => {
      // Plain markdown without session metadata: treat it as history so details
      // in old transcript text do not pop open on load.
      window.msLoadHistory(text, Number.MAX_SAFE_INTEGER)
    }

    // --- find in page (Ctrl+F) ---------------------------------------------
    //
    // Three window functions, driven from the Java side through executeScript:
    //   msFind(query)      -> highlight every match, return the total
    //   msFindStep(dir)    -> move to prev/next match, return 1-based position
    //   msFindClear()      -> unwrap every highlight, restore the plain DOM
    //
    // The rules that keep this safe:
    // - Matches are wrapped in <mark> around whole text nodes only, and
    //   clearing is the exact inverse (replace back, then normalize), so the
    //   Vue-managed DOM returns to the shape Vue made. The Java side only
    //   calls msFind while no stream is in flight, and clears before the next
    //   one starts, so no highlight ever survives into a re-render.
    // - The walker descends into shadow roots, which plain TreeWalker queries
    //   never reach (same reason the link hook reads composedPath).
    // - A match inside a closed <details> is found but not visible, so the
    //   block is opened before scrolling - tagged user-managed up front, the
    //   same mark a manual click earns, so the details observer skips it
    //   instead of slamming it shut.

    let findMarks: HTMLElement[] = []
    let findIndex = -1

    function collectTextNodes(root: Node, out: Text[]) {
      if (root instanceof Text) {
        out.push(root)
        return
      }
      if (root instanceof Element && root.shadowRoot) {
        collectTextNodes(root.shadowRoot, out)
      }
      root.childNodes.forEach(child => collectTextNodes(child, out))
    }

    function highlightMatches(query: string): HTMLElement[] {
      const marks: HTMLElement[] = []
      const q = query.toLowerCase()
      const app = document.getElementById('app')
      if (!app) return marks
      const textNodes: Text[] = []
      collectTextNodes(app, textNodes)
      for (const tn of textNodes) {
        const parent = tn.parentElement
        if (!parent || parent.tagName === 'SCRIPT' || parent.tagName === 'STYLE') continue
        let node: Text | null = tn
        let idx = node.data.toLowerCase().indexOf(q)
        while (node && idx >= 0) {
          const before = node.data.slice(0, idx)
          const matchText = node.data.slice(idx, idx + query.length)
          const after = node.data.slice(idx + query.length)
          const mark = document.createElement('mark')
          mark.className = 'ms-find'
          mark.textContent = matchText
          parent.replaceChild(mark, node)
          if (before) parent.insertBefore(document.createTextNode(before), mark)
          if (after) {
            node = document.createTextNode(after)
            parent.insertBefore(node, mark.nextSibling)
            idx = node.data.toLowerCase().indexOf(q)
          } else {
            node = null
          }
          marks.push(mark)
        }
      }
      return marks
    }

    function openForFind(d: HTMLDetailsElement) {
      // The user-managed tag a manual click earns via onDetailsToggle, applied
      // before the open so applyDetails skips the block instead of closing it
      // again (the observer runs as a microtask, ahead of the toggle event).
      if (!d.dataset.userManaged) {
        d.dataset.userManaged = '1'
        d.dataset.userTurn = String(currentTurn)
      }
      d.open = true
    }

    function openAncestorDetails(el: Element) {
      let node: Node | null = el.parentNode
      while (node) {
        const host = node instanceof ShadowRoot ? node.host : null
        const candidate = host ?? (node instanceof Element ? node : null)
        if (candidate && candidate.tagName === 'DETAILS'
            && !(candidate as HTMLDetailsElement).open) {
          openForFind(candidate as HTMLDetailsElement)
        }
        node = host ? host.parentNode : node.parentNode
      }
    }

    function revealCurrentFindMark() {
      for (let i = 0; i < findMarks.length; i++) {
        findMarks[i].classList.toggle('ms-find-current', i === findIndex)
      }
      const mark = findMarks[findIndex]
      if (!mark) return
      openAncestorDetails(mark)
      mark.scrollIntoView({ block: 'center' })
    }

    window.msFind = (query: string) => {
      window.msFindClear()
      const q = (query ?? '').trim()
      if (q === '') return 0
      // Stop the sticky-bottom follow for as long as the search is up, or every
      // scroll-to-match would be undone by the next scheduled scroll-to-bottom.
      // Set after msFindClear (which re-pins) so the order stays right.
      stick.bottomPinned.value = false
      findMarks = highlightMatches(q)
      if (findMarks.length === 0) return 0
      findIndex = 0
      revealCurrentFindMark()
      return findMarks.length
    }

    window.msFindStep = (direction: number) => {
      // Marks can only disappear under a re-render, which cannot happen while
      // the Java side keeps find out of streaming; the filter is a belt.
      findMarks = findMarks.filter(m => m.isConnected !== false)
      if (findMarks.length === 0) {
        findIndex = -1
        return 0
      }
      const step = direction >= 0 ? 1 : -1
      findIndex = findIndex < 0
        ? 0
        : (findIndex + step + findMarks.length) % findMarks.length
      revealCurrentFindMark()
      return findIndex + 1
    }

    window.msFindClear = () => {
      // Resume the follow-the-bottom behaviour: the search is over, whether the
      // bar was closed or a stream started (the Java side clears on first append).
      // No jump to the bottom - the pin only governs what future content does.
      stick.bottomPinned.value = true
      for (const mark of findMarks) {
        const parent = mark.parentNode
        if (!parent) continue
        parent.replaceChild(document.createTextNode(mark.textContent ?? ''), mark)
        parent.normalize()
      }
      findMarks = []
      findIndex = -1
    }

    onMounted(() => {
      detailsRoot = document.getElementById('app')
      ensureDetailsObserver()
      applyDetails()
    })

    // --- dev-only hand-testing kit (dropped from the production build) --------

    // Vite folds import.meta.env.DEV to false for a build, so the panel markup
    // below is dropped and the timer can never fire in the WebView. The sample
    // strings themselves do stay in the bundle (a few hundred bytes, inert).
    const samples = SAMPLES
    const draft = ref(SAMPLES[1].text)
    let streamTimer: ReturnType<typeof window.setInterval> | undefined

    function loadSample(s: Sample) {
      draft.value = s.text
      window.msLoad(s.text)
    }

    function loadDraft() {
      window.msLoad(draft.value)
    }

    function clearAll() {
      window.msReset()
    }

    /** Push the draft out in small pieces, like a model answering. */
    function streamDraft() {
      window.msReset()
      window.msBeginTurn(1)
      const text = draft.value
      let i = 0
      if (streamTimer !== undefined) {
        window.clearInterval(streamTimer)
      }
      streamTimer = window.setInterval(() => {
        window.msAppend(text.slice(i, i + 12))
        i += 12
        if (i >= text.length) {
          window.msComplete()
          window.clearInterval(streamTimer)
        }
      }, 25)
    }

    /**
     * Sends the report cases straight to the parser and prints what it produced.
     * Rendering proves only that text looks wrong; the node tree is what shows a
     * math_inline node wrapping prose, which is the thing worth filing.
     */
    async function dumpAst() {
      const mod = await import('markstream-vue') as unknown as {
        getMarkdown?: (id?: string) => unknown
        parseMarkdownToStructure?: (md: string, inst: unknown, opts?: unknown) => unknown
      }
      if (typeof mod.getMarkdown !== 'function' || typeof mod.parseMarkdownToStructure !== 'function') {
        console.error('[markstream] markstream-vue does not re-export getMarkdown/parseMarkdownToStructure.'
          + ' Add the parser package and import it here instead.')
        return
      }
      const inst = mod.getMarkdown('currency-report')
      for (const c of AST_CASES) {
        const nodes = mod.parseMarkdownToStructure(c.text, inst, { final: true })
        const json = JSON.stringify(nodes)
        const hits = json.match(/"math_inline"/g)?.length ?? 0
        console.log(`=== ${c.name} ===\ninput: ${c.text}\nmath_inline count: ${hits}\nAST: ${json}\n`)
      }
    }

    return {
      content,
      displayContent,
      finalDoc,
      smoothStreaming,
      contentRoot,
      codeBlockOptions,
      showCodeHeaders,
      samples,
      rawMode,
      draft,
      loadSample,
      loadDraft,
      clearAll,
      streamDraft,
      dumpAst,
    }
  },
  template:
    '<div ref="contentRoot" :class="{ \'hide-code-headers\': !showCodeHeaders }">' +
    // render-code-blocks-as-pre: plain <pre><code> output (PreCodeNode) instead of the
    // enhanced code surface — lighter, no syntax highlighting or copy/diff controls.

    // EXPERIMENT (the knob, not the two props it replaced): the renderer keeps a
    // moving window of ~50 live nodes around the viewport in chat mode, so scrolling
    // mounts and unmounts code blocks as you go. "false" mounts the transcript once
    // and leaves scrolling as pure paint.
    // If a long session eventually starts degrading, try replacing :node-virtual="false"
    // with :max-live-nodes="2000" (or even higher number)
    '  <MarkdownRender mode="chat" :content="displayContent" :final="finalDoc" :smooth-streaming="smoothStreaming" ' +
      ':code-block-options="codeBlockOptions" :node-virtual="false" render-code-blocks-as-pre />' +
    (import.meta.env.DEV
      ? '<div style="position:fixed;left:0;right:0;bottom:0;z-index:9;border-top:1px solid #b0a98f;' +
        'background:#fffdf5;padding:6px 10px;box-shadow:0 -2px 8px rgb(0 0 0 / 15%);font:12px system-ui">' +
        '<div v-if="rawMode" style="color:#a00;font-weight:600">raw mode: currency guard is OFF</div>' +
        '<div style="display:flex;flex-wrap:wrap;gap:6px;align-items:center">' +
        '<button v-for="s in samples" :key="s.name" :title="s.note" @click="loadSample(s)">{{ s.name }}</button>' +
        '<span style="flex:1"></span>' +
        '<button @click="streamDraft">stream draft</button>' +
        '<button @click="loadDraft">load draft</button>' +
        '<button @click="clearAll">clear</button>' +
        '<button title="show/hide the code block header bar" @click="showCodeHeaders = !showCodeHeaders">code header: {{ showCodeHeaders ? "on" : "off" }}</button>' +
        '<button title="Print the parsed node tree for the four report cases to the browser console" @click="dumpAst">dump AST</button>' +
        '</div>' +
        '<textarea v-model="draft" rows="5" style="width:100%;margin-top:6px;font:12px ui-monospace,monospace"></textarea>' +
        '</div>'
      : '') +
    '</div>',
})

app.mount('#app')
