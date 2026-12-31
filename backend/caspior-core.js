// Caspior Core — Central Intelligence & Orchestration Layer (v122)
// Implements the 6-subsystem AII architecture from the Caspior design blueprint:
//   A. Intent Engine     B. Context Engine       C. Planning Engine
//   D. Agent Coordinator E. Verification Engine  F. Experience Engine
//   + Permission Gateway (validates real-world actions before execution)
//
// Phase 1 active specialists: Research Agent & Creation Agent.
// (Analysis, Vision, Learning, Memory remain structured slots for future phases.)

(function (global) {
  'use strict';

  const PROVIDER_KEY = 'caspior_api_provider';

  function getProvider() {
    try {
      const p = localStorage.getItem(PROVIDER_KEY);
      return p === 'groq' ? 'groq' : 'gemini';
    } catch (_) {
      return 'gemini';
    }
  }

  function setProvider(provider) {
    const clean = provider === 'groq' ? 'groq' : 'gemini';
    try {
      localStorage.setItem(PROVIDER_KEY, clean);
    } catch (_) {}
    return clean;
  }

  // A. Intent Engine
  const IntentEngine = {
    classify(text) {
      const low = String(text || '').toLowerCase();
      if (/\b(open|khol|call|whatsapp|sms|alarm|reminder|schedule|set|delete|send|tap|scroll)\b/i.test(low)) {
        return { intent: 'action', desiredOutcome: 'Verified device or app action', confidence: 0.85 };
      }
      if (/\b(camera|photo|image|screenshot|dekh|scan|read this)\b/i.test(low)) {
        return { intent: 'vision', desiredOutcome: 'Visual interpretation', confidence: 0.8 };
      }
      if (/\b(search|khojo|find|lookup|latest|news|price|who is|when is|where is|meaning|facts?)\b/i.test(low)) {
        return { intent: 'research', desiredOutcome: 'Verified factual summary', confidence: 0.88 };
      }
      if (/\b(create|build|write|draft|plan|roadmap|code|design|app|website|document|prototype)\b/i.test(low)) {
        return { intent: 'creation', desiredOutcome: 'Structured plan or deliverable', confidence: 0.85 };
      }
      if (/\b(compare|pros and cons|risk|feasibility|decide|decision|analyze|analysis|better)\b/i.test(low)) {
        return { intent: 'analysis', desiredOutcome: 'Trade-offs and risks review', confidence: 0.8 };
      }
      if (/\b(learn|study|explain|samjhao|teach|course|exam|programming|kaise)\b/i.test(low)) {
        return { intent: 'learning', desiredOutcome: 'Structured learning guide', confidence: 0.82 };
      }
      return { intent: 'chat', desiredOutcome: 'Natural conversational response', confidence: 0.7 };
    }
  };

  // B. Context Engine
  const ContextEngine = {
    state: {
      lastIntent: 'chat',
      activeTask: null,
      lastFeedback: null,
      updatedAt: Date.now()
    },
    build(input, extra = {}) {
      const ctx = {
        input: String(input || '').trim(),
        persona: extra.persona === 'jarvis' ? 'jarvis' : 'lyra',
        provider: getProvider(),
        lastIntent: this.state.lastIntent,
        activeTask: this.state.activeTask,
        timestamp: Date.now()
      };
      return ctx;
    },
    update(patch = {}) {
      this.state = { ...this.state, ...patch, updatedAt: Date.now() };
      return this.state;
    }
  };

  // C. Planning Engine (Starts with Orchestrator + 2 active specialists)
  const PlanningEngine = {
    plan(intentObj) {
      switch (intentObj.intent) {
        case 'research':
          return { specialist: 'research_agent', active: true, tools: ['web_search_grounding'] };
        case 'creation':
        case 'learning':
          return { specialist: 'creation_agent', active: true, tools: ['structured_output'] };
        case 'analysis':
          return { specialist: 'analysis_agent', active: false, fallback: 'creation_agent', tools: ['structured_output'] };
        case 'vision':
          return { specialist: 'vision_agent', active: false, fallback: 'core_direct', tools: ['camera_snapshot'] };
        case 'action':
          return { specialist: 'core_action', active: true, tools: ['native_agent_bridge'] };
        default:
          return { specialist: 'core_direct', active: true, tools: [] };
      }
    }
  };

  // Permission Gateway (Validates real-world or destructive actions)
  const PermissionGateway = {
    validate(intentObj, context) {
      if (intentObj.intent !== 'action') {
        return { status: 'approved', requiresConfirmation: false, reason: 'Read-only or conversational request.' };
      }
      const low = String(context.input || '').toLowerCase();
      const sensitive = /\b(delete|send|call|whatsapp|sms|pay|transfer|uninstall|wipe)\b/i.test(low);
      if (sensitive) {
        return {
          status: 'needs_confirmation',
          requiresConfirmation: true,
          reason: 'Action modifies data or communicates externally; user approval required.'
        };
      }
      return { status: 'approved', requiresConfirmation: false, reason: 'Safe navigation or local action.' };
    }
  };

  // D. Agent Coordinator (Prepares structured task delegation)
  const AgentCoordinator = {
    delegate(plan, intentObj, context) {
      const target = plan.active ? plan.specialist : (plan.fallback || 'core_direct');
      return {
        agent: target,
        requestedSpecialist: plan.specialist,
        intent: intentObj.intent,
        desiredOutcome: intentObj.desiredOutcome,
        tools: plan.tools,
        personaMode: context.persona,
        provider: context.provider
      };
    }
  };

  // E. Verification Engine
  const VerificationEngine = {
    check(resultText, delegation) {
      const clean = String(resultText || '').trim();
      const hasContent = clean.length > 0;
      return {
        complete: hasContent,
        consistent: hasContent && !/\[object Object\]|undefined/.test(clean),
        provider: delegation.provider,
        agent: delegation.agent
      };
    }
  };

  // F. Experience Engine (Decides adaptive workspace UI spec)
  const ExperienceEngine = {
    buildWorkspaceSpec(intentObj, permission) {
      if (permission.requiresConfirmation) {
        return { view: 'confirm_action', label: 'Needs Confirmation', tone: 'action' };
      }
      switch (intentObj.intent) {
        case 'research': return { view: 'info_card', label: 'Research Mode', tone: 'info_search' };
        case 'creation': return { view: 'plan_checklist', label: 'Creation Workspace', tone: 'plan' };
        case 'learning': return { view: 'learning_view', label: 'Learning Mode', tone: 'learning' };
        case 'analysis': return { view: 'decision_card', label: 'Analysis View', tone: 'decision' };
        case 'vision':   return { view: 'camera_vision', label: 'Vision Mode', tone: 'action' };
        case 'action':   return { view: 'action_bar', label: 'Action Mode', tone: 'action' };
        default:         return { view: 'chat', label: 'Chat', tone: 'casual' };
      }
    }
  };

  // Full End-to-End Orchestrator Pipeline
  function routeRequest(input, extra = {}) {
    const context = ContextEngine.build(input, extra);
    const intentObj = IntentEngine.classify(input);
    const plan = PlanningEngine.plan(intentObj);
    const delegation = AgentCoordinator.delegate(plan, intentObj, context);
    const permission = PermissionGateway.validate(intentObj, context);
    const workspace = ExperienceEngine.buildWorkspaceSpec(intentObj, permission);

    ContextEngine.update({
      lastIntent: intentObj.intent,
      activeTask: delegation.agent
    });

    return { context, intent: intentObj, plan, delegation, permission, workspace };
  }

  global.CaspiorCore = {
    version: 'v122',
    getProvider,
    setProvider,
    IntentEngine,
    ContextEngine,
    PlanningEngine,
    AgentCoordinator,
    VerificationEngine,
    PermissionGateway,
    ExperienceEngine,
    routeRequest
  };
})(window);
