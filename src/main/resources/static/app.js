// AI 分身实验室 - 前端脚本

// 生产环境使用相对路径，开发环境可以改为 'http://localhost:8080/api'
const API_BASE = '/api';

// 全局状态机
const state = {
    userId: null,
    conversationId: null,
    conversations: [],
    personas: [],                // PersonaCard[]（长度16，或按后端返回）
    personasById: {},            // Record<string, PersonaCard>
    personasLoading: false,       // boolean
    personasError: null,          // string|null
    activePersonaId: null,      // single
    selectedPersonaIds: [],     // group (数组，不再是 Set)
    isSending: false,
    requestSeq: 0,
    lastHandledSeq: 0,
    debugShowJson: false,
    // Step 3: 群聊锁定状态
    isGroupSelectionLocked: false,
    lockedPersonaIds: [],
    // 单聊锁定状态
    isSingleSelectionLocked: false,
    lockedPersonaId: null,
    isRequestPending: false
};

// Step 4.1: 16 MBTI 列表（用于兜底）
const MBTI_TYPES = [
    'INTJ', 'INTP', 'ENTJ', 'ENTP',
    'INFJ', 'INFP', 'ENFJ', 'ENFP',
    'ISTJ', 'ISFJ', 'ESTJ', 'ESFJ',
    'ISTP', 'ISFP', 'ESTP', 'ESFP'
];

// DOM 元素
let userIdDisplay, resetBtn, chatContainer, messageInput, sendBtn;
let personaList, personaCount, initPersonasBtn, chatModeDisplay, mentionDropdown, personaPanel;
let conversationList, newConversationBtn, groupLockNotice;
let personaFormModal, personaForm, closePersonaFormModal, cancelPersonaForm;

// 初始化
document.addEventListener('DOMContentLoaded', function() {
    userIdDisplay = document.getElementById('userIdDisplay');
    resetBtn = document.getElementById('resetBtn');
    chatContainer = document.getElementById('chatContainer');
    messageInput = document.getElementById('messageInput');
    if (!messageInput) {
        console.error('messageInput element not found during initialization');
    } else {
        console.debug('messageInput element found:', messageInput);
    }
    sendBtn = document.getElementById('sendBtn');
    personaList = document.getElementById('personaList');
    personaCount = document.getElementById('personaCount');
    initPersonasBtn = document.getElementById('initPersonasBtn');
    chatModeDisplay = document.getElementById('chatModeDisplay');
    mentionDropdown = document.getElementById('mentionDropdown');
    if (!mentionDropdown) {
        console.warn('mentionDropdown element not found during initialization');
    } else {
        console.debug('mentionDropdown element found:', mentionDropdown);
    }
    personaPanel = document.getElementById('personaPanel');
    conversationList = document.getElementById('conversationList');
    newConversationBtn = document.getElementById('newConversationBtn');
    groupLockNotice = document.getElementById('groupLockNotice');
    
    // 人格生成表单模态框元素
    personaFormModal = document.getElementById('personaFormModal');
    personaForm = document.getElementById('personaForm');
    closePersonaFormModal = document.getElementById('closePersonaFormModal');
    cancelPersonaForm = document.getElementById('cancelPersonaForm');

    // 绑定事件
    resetBtn.addEventListener('click', handleResetIdentity);
    sendBtn.addEventListener('click', handleSendMessage);
    initPersonasBtn.addEventListener('click', handleInitPersonas);
    newConversationBtn.addEventListener('click', handleNewConversation);
    
    // 人格生成表单事件
    closePersonaFormModal.addEventListener('click', hidePersonaFormModal);
    cancelPersonaForm.addEventListener('click', hidePersonaFormModal);
    personaForm.addEventListener('submit', handlePersonaFormSubmit);
    
    // 点击模态框外部关闭
    personaFormModal.addEventListener('click', function(e) {
        if (e.target === personaFormModal) {
            hidePersonaFormModal();
        }
    });
    
    if (messageInput) {
        console.log('[Init] Binding event listeners to messageInput');
        console.log('[Init] messageInput element:', messageInput);
        console.log('[Init] messageInput.disabled:', messageInput.disabled);
        
        // 立即启用输入框（如果被禁用）
        if (messageInput.disabled) {
            messageInput.disabled = false;
            console.log('[Init] messageInput enabled');
        }
        
        // 统一的事件处理函数
        const handleInputEvent = function(e) {
            console.log('[Input Event] Triggered!', {
                value: this.value,
                chatMode: getChatMode(),
                disabled: this.disabled,
                type: e.type,
                inputType: e.inputType
            });
            if (this.disabled) {
                console.warn('[Input Event] messageInput is disabled, event ignored');
                return;
            }
        this.style.height = 'auto';
        this.style.height = Math.min(this.scrollHeight, 120) + 'px';
            // 启用 @ 功能（检查群聊模式）
        handleMentionInput(this);
        };
        
        // 绑定 input 事件（使用 capture 模式确保捕获）
        messageInput.addEventListener('input', handleInputEvent, false);
        
        // 也监听 compositionend 事件（中文输入法）
        messageInput.addEventListener('compositionend', function(e) {
            console.log('[Compositionend] Event triggered');
            setTimeout(() => {
                if (!this.disabled) {
                    handleMentionInput(this);
                }
            }, 0);
        }, false);
        
        // 绑定 keydown 事件（处理下拉菜单导航和 @ 键检测）
        messageInput.addEventListener('keydown', function(e) {
            console.log('[Keydown] Event triggered, key:', e.key, 'shiftKey:', e.shiftKey);
            
            // 如果 @ 下拉菜单可见，使用方向键和 Enter 选择
            if (mentionDropdownVisible && mentionDropdown && !mentionDropdown.classList.contains('hidden')) {
                const items = mentionDropdown.querySelectorAll('div');
                let selectedIndex = -1;
                items.forEach((item, index) => {
                    if (item.classList.contains('bg-blue-100')) {
                        selectedIndex = index;
                        item.classList.remove('bg-blue-100');
                    }
                });
                
                if (e.key === 'ArrowDown') {
                    e.preventDefault();
                    selectedIndex = (selectedIndex + 1) % items.length;
                    items[selectedIndex].classList.add('bg-blue-100');
                    items[selectedIndex].scrollIntoView({ block: 'nearest' });
                    return;
                } else if (e.key === 'ArrowUp') {
                    e.preventDefault();
                    selectedIndex = selectedIndex <= 0 ? items.length - 1 : selectedIndex - 1;
                    items[selectedIndex].classList.add('bg-blue-100');
                    items[selectedIndex].scrollIntoView({ block: 'nearest' });
                    return;
                } else if (e.key === 'Enter' && selectedIndex >= 0) {
                    e.preventDefault();
                    items[selectedIndex].click();
                    return;
                } else if (e.key === 'Escape') {
                    e.preventDefault();
                    hideMentionDropdown();
                    return;
                }
            }
            
            // 检测 @ 键（可能是 Shift+2 或直接输入 @）
            if (e.key === '@' || (e.shiftKey && e.key === '2')) {
                console.log('[Keydown] @ key pressed! disabled:', this.disabled);
                // 不阻止默认行为，让 input 事件正常触发
            }
            
            // 正常发送消息
            if (e.key === 'Enter' && !e.shiftKey && !mentionDropdownVisible) {
                e.preventDefault();
                handleSendMessage();
            }
        }, false);
        
        // 测试：直接触发一个测试事件
        setTimeout(() => {
            console.log('[Init] Testing event binding...');
            console.log('[Init] messageInput.disabled:', messageInput.disabled);
            console.log('[Init] messageInput.value:', messageInput.value);
            // 尝试手动触发 input 事件
            const testEvent = new Event('input', { bubbles: true });
            messageInput.dispatchEvent(testEvent);
            console.log('[Init] Test event dispatched');
        }, 1000);
        
        console.log('[Init] Event listeners bound successfully');
    } else {
        console.error('[Init] messageInput is null, cannot bind event listeners');
    }

    // 点击外部关闭 @ 提示
    document.addEventListener('click', function(e) {
        if (mentionDropdown && !mentionDropdown.contains(e.target) && e.target !== messageInput) {
            hideMentionDropdown();
        }
    });

    // 初始化流程
    init();
});

/**
 * B1: 计算聊天模式
 */
function getChatMode() {
    if (state.selectedPersonaIds.length >= 2) return "group";
    if (state.activePersonaId) return "single";
    return "all";
}

/**
 * 初始化：获取或创建 userId，加载 personas 和历史
 */
async function init() {
    try {
        // 尝试从 session 获取 userId（登录用户）
        try {
            const response = await fetch('/api/auth/me', {
                credentials: 'include'  // 包含Cookie，确保Session能够传递
            });
            if (response.ok) {
                const data = await response.json();
                if (data.ok && data.userId) {
                    state.userId = data.userId;
                    localStorage.setItem('userId', state.userId);
                    if (data.username) {
                        userIdDisplay.textContent = data.username;
                    } else {
                        userIdDisplay.textContent = state.userId.substring(0, 8) + '...';
                    }
                    console.log('Current userId from session:', state.userId);
                } else {
                    // 未登录，重定向到登录页
                    window.location.href = '/login';
                    return;
                }
            } else if (response.status === 401) {
                // 未登录，重定向到登录页
                window.location.href = '/login';
                return;
            } else {
                // 其他错误，尝试创建匿名用户（兼容旧逻辑）
                throw new Error('Failed to get current user');
            }
        } catch (error) {
            // 如果获取失败，尝试创建匿名用户（兼容旧逻辑，但会被拦截器拦截）
            console.log('Failed to get current user, redirecting to login...');
            window.location.href = '/login';
            return;
        }

        // 加载会话列表
        await loadConversations();

        // conversationId 初始化
        state.conversationId = localStorage.getItem('conversationId');
        if (!state.conversationId) {
            // 如果没有 conversationId，创建一个新会话
            console.log('No conversationId found, creating new conversation...');
            await createNewConversation();
        }

        // Step 4.1: 加载 personas（如果已有 userId）
        if (state.userId) {
            await loadPersonas();
        }

        // 拉取历史消息并渲染
        await loadHistory();
        
        // Step 3: 初始化 UI 状态
        updateGroupLockUI();
        
        // 确保输入框已启用（如果不在发送状态）
        if (messageInput && !state.isSending) {
            messageInput.disabled = false;
            console.log('[Init] messageInput enabled after initialization');
        }
    } catch (error) {
        console.error('Init failed:', error);
        showSystemMessage('初始化失败，请刷新页面重试');
    }
}

/**
 * API: 创建匿名用户
 */
async function apiCreateAnonymousUser() {
    try {
        const response = await fetch(`${API_BASE}/auth/anonymous`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            credentials: 'include'  // 包含Cookie，确保Session能够传递
        });

        if (!response.ok) {
            const error = await response.json();
            throw new Error(error.message || 'Failed to create user');
        }

        const data = await response.json();
        return data.userId;
    } catch (error) {
        console.error('apiCreateAnonymousUser error:', error);
        throw error;
    }
}

/**
 * Step 4.1: 统一字段名处理（personaId 或 persona_id）
 */
function normalizePersona(persona) {
    const normalized = {
        personaId: persona.personaId || persona.persona_id || '',
        mbti: persona.mbti || persona.personaId || persona.persona_id || '',
        personaJson: persona.personaJson || persona.persona_json || null,
        // 可选字段（从 personaJson 中提取或直接提供）
        displayName: persona.displayName || persona.display_name || null,
        tagline: persona.tagline || null,
        traits: persona.traits || null,
        communicationStyle: persona.communicationStyle || persona.communication_style || null
    };
    
    // 如果 personaJson 存在，尝试从中提取字段
    if (normalized.personaJson) {
        try {
            const json = typeof normalized.personaJson === 'string' 
                ? JSON.parse(normalized.personaJson) 
                : normalized.personaJson;
            
            if (!normalized.displayName && json.display_name) {
                normalized.displayName = json.display_name;
            }
            if (!normalized.tagline && json.tagline) {
                normalized.tagline = json.tagline;
            }
            if (!normalized.traits && json.traits && Array.isArray(json.traits)) {
                normalized.traits = json.traits;
            }
            if (!normalized.communicationStyle && json.communication_style) {
                normalized.communicationStyle = json.communication_style;
            }
        } catch (e) {
            console.warn('Failed to parse personaJson:', e);
        }
    }
    
    return normalized;
}

/**
 * Step 4.1: 生成兜底 PersonaCard（16 MBTI 列表）
 */
function createFallbackPersonas() {
    return MBTI_TYPES.map(mbti => ({
        personaId: mbti,
        mbti: mbti,
        displayName: mbti,
        tagline: '风格待完善',
        traits: null,
        communicationStyle: null,
        personaJson: null
    }));
}

/**
 * Step 4.1: 设置 personas 数据
 */
function setPersonas(personas) {
    state.personas = personas.map(normalizePersona);
    state.personasById = {};
    state.personas.forEach(p => {
        state.personasById[p.personaId] = p;
    });
    console.log('Personas loaded:', state.personas.length);
}

/**
 * Step 4.1: 设置错误状态
 */
function setPersonasError(error) {
    state.personasError = error;
    console.error('Personas loading error:', error);
    // 使用兜底数据
    const fallbackPersonas = createFallbackPersonas();
    setPersonas(fallbackPersonas);
}

/**
 * API: 加载 personas
 */
async function apiLoadPersonas(userId) {
    try {
        const response = await fetch(`${API_BASE}/personas?userId=${encodeURIComponent(userId)}`, {
            method: 'GET',
            headers: { 'Content-Type': 'application/json' },
            credentials: 'include'  // 包含Cookie，确保Session能够传递
        });

        if (!response.ok) {
            const error = await response.json();
            throw new Error(error.message || 'Failed to load personas');
        }

        const data = await response.json();
        return data.personas || [];
    } catch (error) {
        console.error('apiLoadPersonas error:', error);
        throw error;
    }
}

/**
 * API: 生成 personas（调用 Coze Init_16_Personas Flow）
 */
async function apiGeneratePersonas(userId, profilePatch) {
    try {
        const response = await fetch(`${API_BASE}/personas/generate`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            credentials: 'include',  // 包含Cookie，确保Session能够传递
            body: JSON.stringify({ 
                userId: userId, 
                profilePatch: profilePatch || null
            })
        });

        if (!response.ok) {
            const error = await response.json();
            throw new Error(error.message || 'Failed to generate personas');
        }

        return await response.json();
    } catch (error) {
        console.error('apiGeneratePersonas error:', error);
        throw error;
    }
}

/**
 * API: 初始化 personas（保留用于调试，已废弃）
 */
async function apiInitPersonas(userId, personasData) {
    try {
        const response = await fetch(`${API_BASE}/personas/init`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            credentials: 'include',  // 包含Cookie，确保Session能够传递
            body: JSON.stringify({ userId: userId, personas: personasData })
        });

        if (!response.ok) {
            const error = await response.json();
            throw new Error(error.message || 'Failed to init personas');
        }

        return await response.json();
    } catch (error) {
        console.error('apiInitPersonas error:', error);
        throw error;
    }
}

/**
 * API: 发送消息（支持 conversationId）
 */
async function apiSendMessage(userId, conversationId, message, mode, selectedPersonaIds) {
    try {
        const response = await fetch(`${API_BASE}/chat/send`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            credentials: 'include',  // 包含Cookie，确保Session能够传递
            body: JSON.stringify({ 
                userId, 
                conversationId,
                message,
                mode,
                selectedPersonaIds
            })
        });

        if (!response.ok) {
            const error = await response.json();
            throw new Error(error.message || 'Failed to send message');
        }

        const data = await response.json();
        return data;
    } catch (error) {
        console.error('apiSendMessage error:', error);
        throw error;
    }
}

/**
 * API: 发送群聊消息（多个分身发言）
 */
async function apiSendMultiMessage(userId, conversationId, message, selectedPersonaIds) {
    try {
        const response = await fetch(`${API_BASE}/chat/multi`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            credentials: 'include',  // 包含Cookie，确保Session能够传递
            body: JSON.stringify({ 
                userId, 
                conversationId,
                message,
                selectedPersonaIds
            })
        });

        if (!response.ok) {
            const error = await response.json();
            throw new Error(error.message || 'Failed to send multi message');
        }

        const data = await response.json();
        return data;
    } catch (error) {
        console.error('apiSendMultiMessage error:', error);
        throw error;
    }
}

/**
 * API: 创建新会话
 */
async function apiCreateConversation(userId) {
    try {
        const response = await fetch(`${API_BASE}/conversations`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            credentials: 'include',  // 包含Cookie，确保Session能够传递
            body: JSON.stringify({ userId })
        });

        if (!response.ok) {
            const error = await response.json();
            throw new Error(error.message || 'Failed to create conversation');
        }

        const data = await response.json();
        return data;
    } catch (error) {
        console.error('apiCreateConversation error:', error);
        throw error;
    }
}

/**
 * API: 获取会话列表
 */
async function apiGetConversations(userId) {
    try {
        const response = await fetch(`${API_BASE}/conversations?userId=${encodeURIComponent(userId)}`, {
            method: 'GET',
            headers: { 'Content-Type': 'application/json' },
            credentials: 'include'  // 包含Cookie，确保Session能够传递
        });

        if (!response.ok) {
            const error = await response.json();
            throw new Error(error.message || 'Failed to get conversations');
        }

        const data = await response.json();
        return data.conversations || [];
    } catch (error) {
        console.error('apiGetConversations error:', error);
        throw error;
    }
}

/**
 * API: 删除会话
 */
async function apiDeleteConversation(userId, conversationId) {
    try {
        const response = await fetch(`${API_BASE}/conversations?userId=${encodeURIComponent(userId)}&conversationId=${encodeURIComponent(conversationId)}`, {
            method: 'DELETE',
            headers: { 'Content-Type': 'application/json' },
            credentials: 'include'  // 包含Cookie，确保Session能够传递
        });

        if (!response.ok) {
            const error = await response.json();
            throw new Error(error.message || 'Failed to delete conversation');
        }

        const data = await response.json();
        return data;
    } catch (error) {
        console.error('apiDeleteConversation error:', error);
        throw error;
    }
}

/**
 * API: 加载历史消息（支持 conversationId）
 */
async function apiLoadHistory(userId, conversationId) {
    try {
        let url = `${API_BASE}/chat/history?userId=${encodeURIComponent(userId)}`;
        if (conversationId) {
            url += `&conversationId=${encodeURIComponent(conversationId)}`;
        }
        
        const response = await fetch(url, {
            method: 'GET',
            headers: { 'Content-Type': 'application/json' },
            credentials: 'include'  // 包含Cookie，确保Session能够传递
        });

        if (!response.ok) {
            const error = await response.json();
            throw new Error(error.message || 'Failed to load history');
        }

        const data = await response.json();
        return data.messages || [];
    } catch (error) {
        console.error('apiLoadHistory error:', error);
        throw error;
    }
}

/**
 * 加载会话列表并渲染
 */
async function loadConversations() {
    try {
        state.conversations = await apiGetConversations(state.userId);
        renderConversations();
    } catch (error) {
        console.error('loadConversations error:', error);
        showSystemMessage('加载会话列表失败');
    }
}

/**
 * 渲染会话列表
 */
function renderConversations() {
    conversationList.innerHTML = '';
    
    if (state.conversations.length === 0) {
        conversationList.innerHTML = '<div class="text-center text-gray-400 text-xs py-4">暂无会话</div>';
        return;
    }

    // 最多显示 20 条
    const displayConversations = state.conversations.slice(0, 20);
    
    displayConversations.forEach(conv => {
        const item = document.createElement('div');
        item.className = `px-3 py-2 rounded-lg transition-colors group ${
            state.conversationId === conv.conversationId 
                ? 'bg-blue-100 border border-blue-300' 
                : 'hover:bg-gray-100'
        }`;
        
        // 内容容器（可点击切换会话）
        const contentContainer = document.createElement('div');
        contentContainer.className = 'flex items-center justify-between cursor-pointer';
        
        const textContainer = document.createElement('div');
        textContainer.className = 'flex-1 min-w-0';
        
        const title = document.createElement('div');
        title.className = 'text-sm font-medium text-gray-800 truncate';
        title.textContent = conv.title || '新对话';
        
        const time = document.createElement('div');
        time.className = 'text-xs text-gray-500 mt-1';
        if (conv.lastMessageAt) {
            const date = new Date(conv.lastMessageAt);
            time.textContent = formatTime(date);
        }
        
        textContainer.appendChild(title);
        textContainer.appendChild(time);
        contentContainer.appendChild(textContainer);
        
        // 删除按钮（始终显示，hover时高亮）
        const deleteBtn = document.createElement('button');
        deleteBtn.className = 'ml-2 p-1 text-gray-400 hover:text-red-600 transition-colors flex-shrink-0';
        deleteBtn.innerHTML = `
            <svg class="w-4 h-4" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M19 7l-.867 12.142A2 2 0 0116.138 21H7.862a2 2 0 01-1.995-1.858L5 7m5 4v6m4-6v6m1-10V4a1 1 0 00-1-1h-4a1 1 0 00-1 1v3M4 7h16"></path>
            </svg>
        `;
        deleteBtn.title = '删除会话';
        deleteBtn.addEventListener('click', (e) => {
            e.stopPropagation(); // 阻止触发切换会话
            handleDeleteConversation(conv.conversationId);
        });
        
        contentContainer.appendChild(deleteBtn);
        item.appendChild(contentContainer);
        
        // 点击切换会话（排除删除按钮）
        textContainer.addEventListener('click', () => switchConversation(conv.conversationId));
        
        conversationList.appendChild(item);
    });
}

/**
 * 格式化时间
 */
function formatTime(date) {
    const now = new Date();
    const diff = now - date;
    const minutes = Math.floor(diff / 60000);
    const hours = Math.floor(diff / 3600000);
    const days = Math.floor(diff / 86400000);
    
    if (minutes < 1) return '刚刚';
    if (minutes < 60) return `${minutes}分钟前`;
    if (hours < 24) return `${hours}小时前`;
    if (days < 7) return `${days}天前`;
    return date.toLocaleDateString('zh-CN');
}

/**
 * 创建新会话
 */
async function createNewConversation() {
    try {
        const data = await apiCreateConversation(state.userId);
        state.conversationId = data.conversationId;
        localStorage.setItem('conversationId', state.conversationId);
        
        // 重新加载会话列表
        await loadConversations();
        
        console.log('Created new conversation:', state.conversationId);
    } catch (error) {
        console.error('createNewConversation error:', error);
        showSystemMessage('创建新会话失败');
    }
}

/**
 * 处理新会话按钮点击
 */
async function handleNewConversation() {
    if (state.isSending) return;
    
    try {
        await createNewConversation();
        
        // Step 3: 重置群聊和单聊锁定状态
        state.isGroupSelectionLocked = false;
        state.lockedPersonaIds = [];
        state.isSingleSelectionLocked = false;
        state.lockedPersonaId = null;
        state.selectedPersonaIds = [];
        state.activePersonaId = null;
        
        // Step 4.1: 如果 personas 为空，重新加载
        if (state.personas.length === 0) {
            await loadPersonas();
        }
        
        // 清空聊天历史
        chatContainer.innerHTML = '<div class="text-center text-gray-400 text-sm py-8">开始对话...</div>';
        
        // 更新 UI
        updateGroupLockUI();
        updateSingleLockUI();
        updateChatModeDisplay();
        renderPersonas();
    } catch (error) {
        console.error('handleNewConversation error:', error);
    }
}

/**
 * 切换会话
 */
async function switchConversation(conversationId) {
    if (state.conversationId === conversationId) return;
    
    try {
        state.conversationId = conversationId;
        localStorage.setItem('conversationId', conversationId);
        
        // Step 3: 切换会话时重置锁定状态（锁定状态是会话级别的，切换后需要重新发送消息才会锁定）
        state.isGroupSelectionLocked = false;
        state.lockedPersonaIds = [];
        state.isSingleSelectionLocked = false;
        state.lockedPersonaId = null;
        
        // 从后端获取会话信息，更新 selectedPersonaIds 和 activePersonaId
        try {
            const response = await fetch(`${API_BASE}/conversations/${conversationId}`, {
                method: 'GET',
                credentials: 'include'
            });
            
            if (response.ok) {
                const data = await response.json();
                console.log('[switchConversation] Conversation data:', data);
                
                if (data.type === 'group' && data.personaIds && data.personaIds.length > 0) {
                    // 群聊模式：更新 selectedPersonaIds
                    state.selectedPersonaIds = data.personaIds;
                    state.activePersonaId = null;
                    console.log('[switchConversation] Updated selectedPersonaIds:', state.selectedPersonaIds);
                } else if (data.type === 'single' && data.personaIds && data.personaIds.length > 0) {
                    // 单聊模式：更新 activePersonaId
                    state.activePersonaId = data.personaIds[0];
                    state.selectedPersonaIds = [];
                    console.log('[switchConversation] Updated activePersonaId:', state.activePersonaId);
                } else {
                    // 未知类型或没有 personaIds，清空选择
                    state.selectedPersonaIds = [];
                    state.activePersonaId = null;
                }
            } else {
                console.warn('[switchConversation] Failed to get conversation info:', response.status);
            }
        } catch (error) {
            console.warn('[switchConversation] Error getting conversation info:', error);
            // 如果获取失败，不清空选择，保持用户当前选择
        }
        
        // 重新渲染会话列表（高亮当前会话）
        renderConversations();
        
        // 加载该会话的历史消息
        await loadHistory();
        
        // 更新 UI
        updateGroupLockUI();
        updateSingleLockUI();
        updateChatModeDisplay();
        renderPersonas();
        
        console.log('Switched to conversation:', conversationId);
    } catch (error) {
        console.error('switchConversation error:', error);
        showSystemMessage('切换会话失败');
    }
}

/**
 * 处理删除会话
 */
async function handleDeleteConversation(conversationId) {
    if (!confirm('确定要删除这个会话吗？删除后将无法恢复。')) {
        return;
    }
    
    try {
        await apiDeleteConversation(state.userId, conversationId);
        
            // 从列表中移除已删除的会话
            state.conversations = state.conversations.filter(c => c.conversationId !== conversationId);
        
        // 如果删除的是当前会话，切换到其他会话或创建新会话
        if (state.conversationId === conversationId) {
            // 清空当前会话ID
            state.conversationId = null;
            
            // 如果有其他会话，切换到第一个
            if (state.conversations.length > 0) {
                await switchConversation(state.conversations[0].conversationId);
            } else {
                // 没有其他会话，清空聊天历史
                chatContainer.innerHTML = '<div class="text-center text-gray-400 text-sm py-8">开始对话...</div>';
                // 重置状态
                state.conversationId = null;
            }
        }
        
        // 重新渲染会话列表（确保UI更新）
        renderConversations();
        
        showSystemMessage('会话已删除');
    } catch (error) {
        console.error('Delete conversation error:', error);
        showSystemMessage('删除会话失败: ' + error.message);
        // 删除失败时也刷新列表，确保状态一致
        await loadConversations();
    }
}

/**
 * Step 4.1: 加载 personas 并渲染
 */
async function loadPersonas() {
    // 如果正在加载，跳过
    if (state.personasLoading) {
        return;
    }
    
    // 如果没有 userId，无法加载
    if (!state.userId) {
        console.warn('Cannot load personas: userId is null');
        return;
    }
    
    state.personasLoading = true;
    state.personasError = null;
    
    try {
        const personas = await apiLoadPersonas(state.userId);
        setPersonas(personas);
        personaCount.textContent = state.personas.length;
        renderPersonas();
        updateInitButton();
        updateChatModeDisplay();
    } catch (error) {
        setPersonasError(error.message || '加载分身列表失败');
        showSystemMessage('加载分身列表失败，已使用兜底数据');
    } finally {
        state.personasLoading = false;
    }
}

/**
 * 渲染 personas 列表
 */
function renderPersonas() {
    personaList.innerHTML = '';
    
    if (state.personas.length === 0) {
        personaList.innerHTML = '<div class="text-center text-gray-400 text-sm py-8">暂无分身</div>';
        return;
    }

    state.personas.forEach(persona => {
        const card = createPersonaCard(persona);
        personaList.appendChild(card);
    });
}

/**
 * 创建 persona 卡片（B2: 交互规则）
 */
function createPersonaCard(persona) {
    const card = document.createElement('div');
    
    // Step 3: 锁定状态下，使用 lockedPersonaIds 判断选中状态
    const isGroupChat = getChatMode() === "group";
    const displaySelectedIds = (isGroupChat && state.isGroupSelectionLocked && state.lockedPersonaIds.length > 0)
        ? state.lockedPersonaIds
        : state.selectedPersonaIds;
    
    const isSelected = displaySelectedIds.includes(persona.personaId);
    const isActive = state.activePersonaId === persona.personaId;
    
    // Step 3: 禁用检查（群聊模式下，锁定或请求中时禁用）
    const isDisabled = shouldDisablePersonaSelection();
    
    // 基础样式
    card.className = 'rounded-xl border bg-white shadow-sm hover:shadow transition relative';
    
    // 选中态
    if (isActive) {
        card.className += ' ring-2 ring-blue-500 bg-blue-50';
    } else if (isSelected) {
        card.className += ' ring-2 ring-purple-500 bg-purple-50';
    }
    
    // Step 3: 禁用态（锁定或请求中）
    if (isDisabled) {
        card.className += ' opacity-60 cursor-not-allowed';
    }
    
    // Checkbox（多选）
    const checkbox = document.createElement('input');
    checkbox.type = 'checkbox';
    checkbox.className = 'absolute top-3 left-3';
    checkbox.checked = isSelected;
    checkbox.disabled = isDisabled;
    checkbox.addEventListener('click', function(e) {
        e.stopPropagation();
        // Step 3: 使用统一的禁用检查
        if (!shouldDisablePersonaSelection()) {
            togglePersonaSelection(persona.personaId);
        }
    });

    // Step 4.1: 显示名称（使用后端数据）
    const displayName = persona.displayName || persona.personaId || '未知';
    const mbtiDiv = document.createElement('div');
    mbtiDiv.className = 'text-lg font-bold text-gray-800 mb-1 ml-10';
    mbtiDiv.textContent = displayName;

    // Step 4.1: 风格描述（使用后端数据，兜底策略）
    const descDiv = document.createElement('div');
    descDiv.className = 'text-xs text-gray-500 ml-10 mb-3';
    
    let description = '点击选择此分身';
    
    // 优先级：communicationStyle > tagline > traits > 默认
    if (persona.communicationStyle) {
        description = persona.communicationStyle;
    } else if (persona.tagline) {
        description = persona.tagline;
    } else if (persona.traits && Array.isArray(persona.traits) && persona.traits.length > 0) {
        description = persona.traits.join('、');
    }
    
    descDiv.textContent = description;

    card.appendChild(checkbox);
    card.appendChild(mbtiDiv);
    card.appendChild(descDiv);

    // 点击卡片：进入单聊模式（B2）
    // Step 3: 禁用状态下不响应点击
    if (!isDisabled) {
        card.addEventListener('click', function(e) {
            if (e.target !== checkbox && !shouldDisablePersonaSelection()) {
                setSingleChatMode(persona.personaId);
            }
        });

        // Ctrl+点击：多选（B2）
        card.addEventListener('click', function(e) {
            if ((e.ctrlKey || e.metaKey) && !shouldDisablePersonaSelection()) {
                e.preventDefault();
                togglePersonaSelection(persona.personaId);
            }
        });
    }

    return card;
}

/**
 * 切换 persona 选择状态（B2）
 */
function togglePersonaSelection(personaId) {
    // Step 3: 检查是否禁用选择
    if (shouldDisablePersonaSelection()) return;
    
    const index = state.selectedPersonaIds.indexOf(personaId);
    if (index > -1) {
        state.selectedPersonaIds.splice(index, 1);
    } else {
        state.selectedPersonaIds.push(personaId);
    }
    
    // 进入 group 模式时清空 activePersonaId
    if (state.selectedPersonaIds.length >= 2) {
        state.activePersonaId = null;
    }
    
    updateChatModeDisplay();
    renderPersonas();
}

/**
 * 设置单聊模式（B2）
 */
function setSingleChatMode(personaId) {
    // Step 3: 检查是否禁用选择
    if (shouldDisablePersonaSelection()) return;
    
    state.activePersonaId = personaId;
    state.selectedPersonaIds = [];
    updateChatModeDisplay();
    renderPersonas();
}

/**
 * Step 3: 判断是否应该禁用 persona 选择
 */
function shouldDisablePersonaSelection() {
    const isGroupChat = getChatMode() === "group";
    const isSingleChat = getChatMode() === "single";
    // 群聊锁定 或 单聊锁定 或 请求进行中
    return (isGroupChat && (state.isGroupSelectionLocked || state.isRequestPending)) ||
           (isSingleChat && (state.isSingleSelectionLocked || state.isRequestPending));
}

/**
 * 更新聊天模式显示（C1）
 */
function updateChatModeDisplay() {
    const mode = getChatMode();
    chatModeDisplay.innerHTML = '';
    
    let text = '';
    let badgeColor = '';
    
    if (mode === 'single') {
        // Step 4.1: 使用 personasById 获取，优先显示 displayName
        const persona = state.personasById[state.activePersonaId];
        const displayName = persona?.displayName || persona?.mbti || state.activePersonaId;
        text = `与 ${displayName} 对话中`;
        badgeColor = 'bg-blue-100 text-blue-700';
    } else if (mode === 'group') {
        // Step 3: 锁定状态下显示 lockedPersonaIds
        const displayIds = (state.isGroupSelectionLocked && state.lockedPersonaIds.length > 0)
            ? state.lockedPersonaIds
            : state.selectedPersonaIds;
        
        // Step 4.1: 使用 personasById 获取，优先显示 displayName
        const selected = displayIds.map(id => {
            const p = state.personasById[id];
            return p?.displayName || p?.mbti || id;
        }).join(' · ');
        text = `群聊：${selected}`;
        badgeColor = 'bg-purple-100 text-purple-700';
    } else {
        text = '全员参与';
        badgeColor = 'bg-gray-100 text-gray-700';
    }
    
    const badge = document.createElement('span');
    badge.className = `text-xs px-2 py-1 rounded-full ${badgeColor}`;
    badge.textContent = mode.toUpperCase();
    
    const textSpan = document.createElement('span');
    textSpan.className = 'text-sm text-gray-600';
    textSpan.textContent = text;
    
    chatModeDisplay.appendChild(textSpan);
    chatModeDisplay.appendChild(badge);
}

/**
 * 更新初始化按钮文本
 */
function updateInitButton() {
    if (state.personas.length === 0) {
        initPersonasBtn.textContent = '生成我的15个分身';
    } else {
        initPersonasBtn.textContent = '重新生成';
    }
}

/**
 * 显示人格生成表单模态框
 */
function showPersonaFormModal() {
    if (personaFormModal) {
        personaFormModal.classList.remove('hidden');
        // 重置表单
        personaForm.reset();
    }
}

/**
 * 隐藏人格生成表单模态框
 */
function hidePersonaFormModal() {
    if (personaFormModal) {
        personaFormModal.classList.add('hidden');
        // 重置表单
        personaForm.reset();
    }
}

/**
 * 处理人格生成表单提交
 */
async function handlePersonaFormSubmit(e) {
    e.preventDefault();
    
    if (state.isSending) return;
    
    // 获取表单数据
    const formData = new FormData(personaForm);
    const nickname = formData.get('nickname')?.trim();
    const mbti = formData.get('mbti');
    const occupation = formData.get('occupation')?.trim();
    const age = formData.get('age')?.trim();
    const hobbies = formData.get('hobbies')?.trim();
    const traits = formData.get('traits')?.trim();
    const goals = formData.get('goals')?.trim();
    const other = formData.get('other')?.trim();
    
    // 验证必填字段
    if (!nickname || !nickname.trim()) {
        alert('请填写昵称（必填）');
        document.getElementById('profileNickname').focus();
        return;
    }
    if (!mbti) {
        alert('请选择MBTI类型（必填）');
        document.getElementById('profileMbti').focus();
        return;
    }
    
    // 构建用户信息描述
    let descriptionParts = [];
    descriptionParts.push(`昵称：${nickname}`);
    descriptionParts.push(`MBTI类型：${mbti}`);
    
    if (occupation) {
        descriptionParts.push(`职业：${occupation}`);
    }
    if (age) {
        descriptionParts.push(`年龄：${age}`);
    }
    if (hobbies) {
        descriptionParts.push(`兴趣爱好：${hobbies}`);
    }
    if (traits) {
        descriptionParts.push(`性格特点：${traits}`);
    }
    if (goals) {
        descriptionParts.push(`目标/愿景：${goals}`);
    }
    if (other) {
        descriptionParts.push(`其他信息：${other}`);
    }
    
    const userProfileDescription = descriptionParts.join('\n');
    
    // 构建 profilePatch
    const profilePatch = {
        nickname: nickname,
        mbti: mbti,
        description: userProfileDescription,
        user_profile: userProfileDescription
    };
    
    if (occupation) profilePatch.occupation = occupation;
    if (age) profilePatch.age = age;
    if (hobbies) {
        // 将兴趣爱好转换为数组
        const hobbiesArray = hobbies.split(/[,\n]/).map(h => h.trim()).filter(h => h);
        profilePatch.hobbies = hobbiesArray;
    }
    if (traits) profilePatch.traits = traits;
    if (goals) profilePatch.goals = goals;
    if (other) profilePatch.other = other;
    
    // 隐藏模态框
    hidePersonaFormModal();
    
    try {
        // E: loading 时禁用交互
        initPersonasBtn.disabled = true;
        initPersonasBtn.textContent = '生成中...';
        updateSendingState(true);
        
        // 显示生成提示
        showSystemMessage('正在生成15个分身，请稍候...');

        // 调用生成接口，传入用户基础信息
        const response = await apiGeneratePersonas(state.userId, profilePatch);

        // E: 成功后重新加载 personas
        await loadPersonas();
        const personaCount = response.personas ? response.personas.length : 0;
        showSystemMessage(`分身生成成功！已生成 ${personaCount} 个分身`);
    } catch (error) {
        console.error('Generate personas error:', error);
        // E: 失败时显示错误提示
        showSystemMessage('生成分身失败: ' + error.message);
    } finally {
        initPersonasBtn.disabled = false;
        updateInitButton();
        updateSendingState(false);
    }
}

/**
 * 生成 personas（调用 Coze Init_16_Personas Flow）
 */
async function handleInitPersonas() {
    if (state.isSending) return;
    
    if (state.personas.length > 0 && !confirm('确定要重新生成吗？这将覆盖现有分身。')) {
        return;
    }

    // 显示表单模态框
    showPersonaFormModal();
}

let mentionDropdownVisible = false;

/**
 * 处理 @ 输入
 */
function handleMentionInput(input) {
    console.log('[handleMentionInput] Called!', {
        input: input,
        inputValue: input?.value,
        inputDisabled: input?.disabled
    });
    
    if (!input) {
        console.warn('[handleMentionInput] input is null');
        return;
    }
    
    if (input.disabled) {
        console.warn('[handleMentionInput] input is disabled, returning');
        return;
    }
    
    try {
        const value = input.value || '';
        const cursorPos = input.selectionStart || 0;
    const textBeforeCursor = value.substring(0, cursorPos);
    const lastAtIndex = textBeforeCursor.lastIndexOf('@');
        
        const chatMode = getChatMode();
        console.log('[handleMentionInput] Processing:', {
            value: value,
            cursorPos: cursorPos,
            lastAtIndex: lastAtIndex,
            chatMode: chatMode,
            selectedPersonaIds: state.selectedPersonaIds
        });

    if (lastAtIndex !== -1) {
        const textAfterAt = textBeforeCursor.substring(lastAtIndex + 1);
            console.log('[handleMentionInput] Found @, textAfterAt:', textAfterAt);
            
            // 只在群聊模式下显示下拉菜单
            if (chatMode === "group") {
                // 如果 @ 后面没有空格或换行，显示下拉菜单
        if (!textAfterAt.match(/[\s\n]/)) {
                    console.log('[handleMentionInput] Calling showMentionDropdown');
            showMentionDropdown(input, lastAtIndex, textAfterAt);
        } else {
                    console.log('[handleMentionInput] Space/newline after @, hiding dropdown');
            hideMentionDropdown();
        }
    } else {
                console.log('[handleMentionInput] Not in group mode, chatMode:', chatMode, 'selectedPersonaIds:', state.selectedPersonaIds);
                hideMentionDropdown();
            }
        } else {
            console.log('[handleMentionInput] No @ found, hiding dropdown');
            hideMentionDropdown();
        }
    } catch (error) {
        console.error('[handleMentionInput] Error:', error, error.stack);
        hideMentionDropdown();
    }
}

/**
 * 显示 @ 提示下拉列表
 */
function showMentionDropdown(input, atIndex, filterText) {
    console.log('[showMentionDropdown] Called with atIndex:', atIndex, 'filterText:', filterText);
    
    // 检查 mentionDropdown 元素是否存在
    if (!mentionDropdown) {
        console.warn('[showMentionDropdown] mentionDropdown element not found, trying to get it again...');
        mentionDropdown = document.getElementById('mentionDropdown');
        if (!mentionDropdown) {
            console.error('[showMentionDropdown] mentionDropdown element still not found. Make sure it exists in chat.html');
            return;
        }
        console.log('[showMentionDropdown] mentionDropdown element found after retry');
    }
    
    // 只在群聊模式下显示 @ 功能
    const chatMode = getChatMode();
    if (chatMode !== "group") {
        console.log('[showMentionDropdown] Not in group mode, hiding dropdown. chatMode:', chatMode);
        hideMentionDropdown();
        return;
    }
    
    // 检查是否有可用的人格
    if (!state || !state.personas || state.personas.length === 0) {
        console.warn('[showMentionDropdown] No personas available. state:', state, 'personas:', state?.personas);
        hideMentionDropdown();
        return;
    }
    
    // 获取群聊中已选中的人格列表（优先使用锁定的，否则使用当前选中的）
    const groupPersonaIds = (state.isGroupSelectionLocked && state.lockedPersonaIds.length > 0)
        ? state.lockedPersonaIds
        : state.selectedPersonaIds;
    
    console.log('[showMentionDropdown] chatMode:', chatMode, 'personas count:', state.personas.length, 
                'groupPersonaIds:', groupPersonaIds, 
                'isGroupSelectionLocked:', state.isGroupSelectionLocked,
                'lockedPersonaIds:', state.lockedPersonaIds);
    
    if (groupPersonaIds.length === 0) {
        console.warn('[showMentionDropdown] No personas selected for group chat');
        hideMentionDropdown();
        return;
    }
    
    mentionDropdownVisible = true;
    mentionDropdown.innerHTML = '';
    
    // 只显示群聊中已选中的人格（不能显示未选中的）
    const availablePersonas = state.personas.filter(p => 
        groupPersonaIds.includes(p.personaId)
    );
    
    console.log('[showMentionDropdown] Available personas for @:', availablePersonas.length, 
                'personaIds:', availablePersonas.map(p => p.personaId || p.mbti));
    
    if (availablePersonas.length === 0) {
        console.warn('[showMentionDropdown] No available personas match groupPersonaIds');
        hideMentionDropdown();
        return;
    }
    
    // 使用 displayName 或 mbti 进行过滤
    const filtered = availablePersonas.filter(p => {
        const searchText = (p.displayName || p.mbti || p.personaId || '').toUpperCase();
        const filter = filterText.toUpperCase();
        return searchText.includes(filter);
    });

    console.debug('Filtered personas:', filtered.length, 'for filter:', filterText);

    if (filtered.length === 0) {
        hideMentionDropdown();
        return;
    }

    filtered.forEach((persona, index) => {
        const item = document.createElement('div');
        item.className = 'px-3 py-2 hover:bg-gray-100 cursor-pointer' + (index === 0 ? ' bg-blue-100' : '');
        // 显示 displayName 或 mbti
        const displayText = persona.displayName || persona.mbti || persona.personaId;
        item.textContent = displayText;
        item.addEventListener('click', function() {
            // 使用 mbti 或 personaId 作为 @ 提及
            const mentionText = persona.mbti || persona.personaId;
            insertMention(input, atIndex, mentionText);
        });
        mentionDropdown.appendChild(item);
    });

    // 先显示下拉菜单以计算高度
    mentionDropdown.classList.remove('hidden');
    mentionDropdown.style.display = 'block';
    
    // 计算下拉菜单位置（在输入框上方）
    const rect = input.getBoundingClientRect();
    const inputArea = document.getElementById('inputArea');
    
    // 使用 requestAnimationFrame 确保 DOM 已更新
    requestAnimationFrame(() => {
        const dropdownHeight = mentionDropdown.offsetHeight || Math.min(filtered.length * 40, 192); // 每个选项约40px，最大192px
        
        if (inputArea) {
            const inputAreaRect = inputArea.getBoundingClientRect();
            const top = inputAreaRect.top - dropdownHeight - 8;
            const left = inputAreaRect.left + 16;
            mentionDropdown.style.top = top + 'px';
            mentionDropdown.style.left = left + 'px';
            mentionDropdown.style.position = 'fixed'; // 使用 fixed 定位，相对于视口
            console.debug('Mention dropdown positioned at:', top, left, 'height:', dropdownHeight);
        } else {
            // 备用方案：使用 input 的位置
            const top = rect.top - dropdownHeight - 8;
            const left = rect.left;
            mentionDropdown.style.top = top + 'px';
            mentionDropdown.style.left = left + 'px';
            mentionDropdown.style.position = 'fixed';
            console.debug('Mention dropdown positioned (fallback) at:', top, left);
        }
    });
}

/**
 * 插入 @ 提及
 */
function insertMention(input, atIndex, mbti) {
    const value = input.value;
    const cursorPos = input.selectionStart;
    const textBeforeAt = value.substring(0, atIndex);
    const textAfterCursor = value.substring(cursorPos);
    
    // 检查 @ 后面是否已经有内容，如果有则替换
    const textAfterAt = textBeforeAt.substring(atIndex + 1);
    const spaceIndex = textAfterAt.search(/[\s\n]/);
    let replaceEnd = cursorPos;
    if (spaceIndex === -1 && textAfterAt.length > 0) {
        // @ 后面有内容但没有空格，替换整个 @ 后面的内容
        replaceEnd = cursorPos;
    } else if (spaceIndex > 0) {
        // @ 后面有内容且有空格，替换到空格前
        replaceEnd = atIndex + 1 + spaceIndex;
    }
    
    const newValue = value.substring(0, atIndex + 1) + mbti + ' ' + value.substring(replaceEnd);
    
    input.value = newValue;
    input.focus();
    const newCursorPos = atIndex + 1 + mbti.length + 1;
    input.setSelectionRange(newCursorPos, newCursorPos);
    
    // 更新 textarea 高度
    input.style.height = 'auto';
    input.style.height = Math.min(input.scrollHeight, 120) + 'px';
    
    hideMentionDropdown();
    input.dispatchEvent(new Event('input'));
}

/**
 * 隐藏 @ 提示下拉列表
 */
function hideMentionDropdown() {
    mentionDropdownVisible = false;
    if (mentionDropdown) {
    mentionDropdown.classList.add('hidden');
        mentionDropdown.style.display = 'none';
    }
}

/**
 * 从消息中提取 @ 提及的人格 ID
 */
function extractMentionedPersonasFromMessage(message) {
    const mentioned = [];
    // 匹配 @ENTP、@INFJ 等格式（@ 后跟大写字母和数字）
    const pattern = /@([A-Z0-9]+)/gi;
    const matches = message.matchAll(pattern);
    
    for (const match of matches) {
        const personaId = match[1].toUpperCase();
        if (!mentioned.includes(personaId)) {
            mentioned.push(personaId);
        }
    }
    
    return mentioned;
}

/**
 * 加载历史消息并渲染
 */
async function loadHistory() {
    try {
        const messages = await apiLoadHistory(state.userId, state.conversationId);
        
        chatContainer.innerHTML = '';
        
        if (messages.length === 0) {
            chatContainer.innerHTML = '<div class="text-center text-gray-400 text-sm py-8">开始对话...</div>';
            return;
        }

        messages.forEach(msg => {
            renderMessage(msg.role, msg.content, msg.timestamp, msg.personaId, 
                         msg.emotionTag, msg.hasCoreInsight, msg.coreInsightNote);
        });

        scrollToBottom();
    } catch (error) {
        console.error('loadHistory error:', error);
        showSystemMessage('加载历史消息失败');
    }
}

/**
 * 渲染 displayText（系统摘要卡片）+ payload 折叠
 */
function renderDisplayText(displayText, payload) {
    const containerDiv = document.createElement('div');
    containerDiv.className = 'flex justify-center my-2';
    
    const cardDiv = document.createElement('div');
    cardDiv.className = 'bg-slate-100 border border-slate-300 text-slate-700 rounded-xl px-4 py-3 text-sm max-w-[80%] w-full';
    
    // Display Text
    const displayTextP = document.createElement('p');
    displayTextP.className = 'mb-2';
    displayTextP.textContent = displayText;
    cardDiv.appendChild(displayTextP);
    
    // "查看结构化数据"按钮
    if (payload) {
        const toggleBtn = document.createElement('button');
        toggleBtn.className = 'text-xs text-blue-600 hover:text-blue-800 flex items-center gap-1 mt-2';
        toggleBtn.innerHTML = '📊 查看结构化数据 <span class="text-gray-400">▼</span>';
        
        const payloadPre = document.createElement('pre');
        payloadPre.className = 'hidden mt-2 text-xs bg-white border border-slate-200 rounded p-2 overflow-x-auto';
        payloadPre.textContent = JSON.stringify(payload, null, 2);
        
        toggleBtn.addEventListener('click', () => {
            const isHidden = payloadPre.classList.contains('hidden');
            if (isHidden) {
                payloadPre.classList.remove('hidden');
                toggleBtn.innerHTML = '📊 查看结构化数据 <span class="text-gray-400">▲</span>';
            } else {
                payloadPre.classList.add('hidden');
                toggleBtn.innerHTML = '📊 查看结构化数据 <span class="text-gray-400">▼</span>';
            }
        });
        
        cardDiv.appendChild(toggleBtn);
        cardDiv.appendChild(payloadPre);
    }
    
    containerDiv.appendChild(cardDiv);
    chatContainer.appendChild(containerDiv);
}

/**
 * 流式显示函数：逐字显示内容
 */
function streamDisplayContent(contentElement, fullContent, speed = 30, onComplete = null) {
    // speed: 每个字符的显示间隔（毫秒），默认30ms
    if (!contentElement || !fullContent) return;
    
    // 如果内容为空，直接返回
    if (fullContent.length === 0) {
        contentElement.textContent = '';
        scrollToBottom();
        if (onComplete) onComplete();
        return;
    }
    
    // 重置内容为空，准备流式显示
    contentElement.textContent = '';
    scrollToBottom();
    
    // 逐字显示
    let currentIndex = 0;
    const streamInterval = setInterval(() => {
        if (currentIndex < fullContent.length) {
            // 每次显示一个字符
            contentElement.textContent = fullContent.substring(0, currentIndex + 1);
            scrollToBottom();
            currentIndex++;
        } else {
            clearInterval(streamInterval);
            // 确保最终内容完整
            contentElement.textContent = fullContent;
            scrollToBottom();
            // 调用完成回调
            if (onComplete) onComplete();
        }
    }, speed);
}

/**
 * 添加消息元数据（Core Insight和时间戳）
 */
function addMessageMetadata(bubbleDiv, role, timestamp, hasCoreInsight, coreInsightNote) {
    // Core Insight（可折叠）
    if (role === 'assistant' && hasCoreInsight && coreInsightNote) {
        const insightContainer = document.createElement('div');
        insightContainer.className = 'mt-2 border-t border-gray-200 pt-2';
        
        const insightToggle = document.createElement('button');
        insightToggle.className = 'text-xs text-blue-600 hover:text-blue-800 flex items-center gap-1';
        insightToggle.innerHTML = '💡 核心洞察 <span class="text-gray-400">▼</span>';
        
        const insightContent = document.createElement('div');
        insightContent.className = 'hidden mt-1 text-xs text-gray-600 bg-gray-50 rounded p-2';
        insightContent.textContent = coreInsightNote;
        
        insightToggle.addEventListener('click', () => {
            const isHidden = insightContent.classList.contains('hidden');
            if (isHidden) {
                insightContent.classList.remove('hidden');
                insightToggle.innerHTML = '💡 核心洞察 <span class="text-gray-400">▲</span>';
            } else {
                insightContent.classList.add('hidden');
                insightToggle.innerHTML = '💡 核心洞察 <span class="text-gray-400">▼</span>';
            }
        });
        
        insightContainer.appendChild(insightToggle);
        insightContainer.appendChild(insightContent);
        bubbleDiv.appendChild(insightContainer);
    }

    // 时间戳
    if (timestamp) {
        const timeSpan = document.createElement('span');
        timeSpan.className = 'text-xs text-slate-400 block mt-1';
        const date = new Date(timestamp);
        timeSpan.textContent = date.toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' });
        bubbleDiv.appendChild(timeSpan);
    }
}

/**
 * 渲染消息（支持群聊 persona badge 和 emotion badge）
 * @param {boolean} useStream - 是否使用流式显示（仅对assistant消息有效）
 */
function renderMessage(role, content, timestamp, personaId, emotionTag, hasCoreInsight, coreInsightNote, useStream = true) {
    const messageDiv = document.createElement('div');
    messageDiv.className = 'flex ' + (role === 'user' ? 'justify-end' : 'justify-start');

    const bubbleDiv = document.createElement('div');
    
    if (role === 'user') {
        // user：右侧蓝底白字
        bubbleDiv.className = 'max-w-[70%] rounded-lg px-4 py-2 bg-blue-600 text-white';
    } else if (role === 'assistant') {
        // assistant：左侧白底 + 边框 + 轻阴影
        bubbleDiv.className = 'max-w-[70%] rounded-lg px-4 py-2 bg-white border border-gray-200 shadow-sm relative';
    } else {
        // system
        bubbleDiv.className = 'max-w-[70%] rounded-lg px-4 py-2 bg-yellow-100 border border-yellow-300 text-yellow-800';
    }

    // 群聊：左上角显示 persona badge 和 emotion badge
    if (role === 'assistant' && personaId) {
        const badgeContainer = document.createElement('div');
        badgeContainer.className = 'flex items-center gap-2 mb-2';
        
        // Step 4.1: Persona badge（使用后端数据）
        const personaBadge = document.createElement('span');
        personaBadge.className = 'text-xs px-2 py-0.5 rounded-full bg-blue-100 text-blue-700 font-medium';
        // 优先显示 displayName，否则显示 mbti，最后显示 personaId
        const persona = state.personasById[personaId];
        const displayText = persona?.displayName || persona?.mbti || personaId;
        personaBadge.textContent = displayText;
        badgeContainer.appendChild(personaBadge);
        
        // Emotion badge
        if (emotionTag) {
            const emotionBadge = document.createElement('span');
            emotionBadge.className = 'text-xs px-2 py-0.5 rounded-full bg-purple-100 text-purple-700';
            emotionBadge.textContent = emotionTag;
            badgeContainer.appendChild(emotionBadge);
        }
        
        bubbleDiv.appendChild(badgeContainer);
    }

    // 普通文本内容
    const contentP = document.createElement('p');
    contentP.className = 'whitespace-pre-wrap break-words';
    
    // 如果是assistant消息且启用流式显示，使用流式显示
    if (role === 'assistant' && useStream && content && content.length > 0) {
        // 先添加到DOM，然后开始流式显示
    bubbleDiv.appendChild(contentP);
        // 注意：Core Insight和时间戳会在流式显示完成后添加
        messageDiv.appendChild(bubbleDiv);
        chatContainer.appendChild(messageDiv);
        scrollToBottom();
        
        // 使用流式显示（流式显示完成后添加Core Insight和时间戳）
        const originalContent = content;
        streamDisplayContent(contentP, content, 30, () => {
            // 流式显示完成后的回调
            addMessageMetadata(bubbleDiv, role, timestamp, hasCoreInsight, coreInsightNote);
        });
            } else {
        // 用户消息或系统消息，直接显示
        contentP.textContent = content;
        bubbleDiv.appendChild(contentP);
        
        // 添加Core Insight和时间戳
        addMessageMetadata(bubbleDiv, role, timestamp, hasCoreInsight, coreInsightNote);
    }

    // assistant 消息右上角标签（如果没有 personaId）
    if (role === 'assistant' && !personaId) {
        const label = document.createElement('span');
        label.className = 'absolute -top-2 -right-2 text-xs px-2 py-0.5 rounded-full bg-gray-100 text-gray-600';
        label.textContent = 'AI';
        bubbleDiv.appendChild(label);
    }

    // 如果已经添加到DOM（流式显示情况），直接返回
    if (role === 'assistant' && useStream && content && content.length > 0) {
        return;
    }

    messageDiv.appendChild(bubbleDiv);
    chatContainer.appendChild(messageDiv);
}

/**
 * 显示系统消息
 */
function showSystemMessage(message) {
    renderMessage('system', message, null, null, null, false, null);
    scrollToBottom();
}

/**
 * 滚动到底部
 */
function scrollToBottom() {
    setTimeout(() => {
        chatContainer.scrollTop = chatContainer.scrollHeight;
    }, 100);
}

/**
 * 发送消息处理（B3: 发送锁 + 不再拼 @）
 */
async function handleSendMessage() {
    if (state.isSending || mentionDropdownVisible) {
        return;
    }

    const userInput = messageInput.value.trim();
    if (!userInput) {
        return;
    }

    // 修复：确保 conversationId 存在
    if (!state.conversationId) {
        try {
            await createNewConversation();
        } catch (error) {
            console.error('Failed to create conversation:', error);
            showSystemMessage('创建会话失败: ' + error.message);
            return;
        }
    }

    // B3: 发送前冻结上下文
    const ctx = {
        mode: getChatMode(),
        selectedPersonaIds: [...state.selectedPersonaIds],
        activePersonaId: state.activePersonaId
    };

    // 发送期间锁定
    state.isSending = true;
    state.isRequestPending = true; // Step 3: 设置请求 pending 状态
    const seq = ++state.requestSeq;
    
    // 禁用交互
    updateSendingState(true);

    try {
        // 乐观更新 - 立即渲染用户消息（保持原输入，不修改）
        renderMessage('user', userInput, new Date().toISOString(), null, null, false, null);
        scrollToBottom();

        // 清空输入框
        messageInput.value = '';
        messageInput.style.height = 'auto';

        // E: 根据 chatMode 调用不同的 API
        if (ctx.mode === "group") {
            // 群聊：调用 /api/chat/multi
            // 提取 @ 提及的人格（如果有）
            const mentionedPersonaIds = extractMentionedPersonasFromMessage(userInput);
            const selectedIds = ctx.selectedPersonaIds.length >= 2 
                ? ctx.selectedPersonaIds 
                : [];
            
            // 发送消息（包含 @ 提及，后端会处理）
            const multiResponse = await apiSendMultiMessage(
                state.userId,
                state.conversationId,
                userInput, // 保留 @ 提及，后端会提取并处理
                selectedIds
            );

            // 只处理最新响应（防乱序）
            if (seq === state.requestSeq) {
                // Step 3: 更新群聊锁定状态
                if (multiResponse.selectionLocked !== undefined) {
                    state.isGroupSelectionLocked = multiResponse.selectionLocked;
                }
                if (multiResponse.lockedPersonaIds && Array.isArray(multiResponse.lockedPersonaIds)) {
                    state.lockedPersonaIds = [...multiResponse.lockedPersonaIds];
                    // 严格模式：锁定后将 selectedPersonaIds 同步为 lockedPersonaIds
                    if (state.isGroupSelectionLocked && state.lockedPersonaIds.length > 0) {
                        state.selectedPersonaIds = [...state.lockedPersonaIds];
                    }
                }
                
                // B1: 渲染 displayText（系统摘要卡片）
                if (multiResponse.displayText && multiResponse.displayText.trim()) {
                    renderDisplayText(multiResponse.displayText, multiResponse.payload);
                }
                
                // 渲染每个 persona 的回复
                if (multiResponse.replies && multiResponse.replies.length > 0) {
                    multiResponse.replies.forEach(reply => {
                        renderMessage('assistant', reply.content, reply.timestamp, 
                                     reply.personaId, reply.emotionTag, 
                                     reply.hasCoreInsight, reply.coreInsightNote);
                    });
                }
                scrollToBottom();
                
                // 修复：如果返回了新的 conversationId，更新 state
                if (multiResponse.conversationId && multiResponse.conversationId !== state.conversationId) {
                    state.conversationId = multiResponse.conversationId;
                    localStorage.setItem('conversationId', multiResponse.conversationId);
                    console.log('Updated conversationId from multi response:', multiResponse.conversationId);
                }
                
                // 更新 UI（显示锁定提示、更新选择状态）
                updateGroupLockUI();
                renderPersonas();
                updateChatModeDisplay();
            }
        } else if (ctx.mode === "all") {
            // 全员模式：获取所有15个人格ID，调用群聊API
            const allPersonaIds = state.personas.map(p => p.personaId).filter(id => id);
            const multiResponse = await apiSendMultiMessage(
                state.userId,
                state.conversationId,
                userInput,
                allPersonaIds.length > 0 ? allPersonaIds : []
            );
            
            // 只处理最新响应（防乱序）
            if (seq === state.requestSeq) {
                // 渲染 displayText（如果有）
                if (multiResponse.displayText) {
                    renderDisplayText(multiResponse.displayText, multiResponse.payload);
                }
                
                // 渲染每个 persona 的回复
                if (multiResponse.replies && multiResponse.replies.length > 0) {
                    multiResponse.replies.forEach(reply => {
                        renderMessage('assistant', reply.content, reply.timestamp, 
                                     reply.personaId, reply.emotionTag, 
                                     reply.hasCoreInsight, reply.coreInsightNote);
                    });
                }
                
                scrollToBottom();
                
                // 更新群聊锁定状态
                if (multiResponse.selectionLocked !== undefined) {
                    state.isGroupSelectionLocked = multiResponse.selectionLocked;
                    state.lockedPersonaIds = multiResponse.lockedPersonaIds || [];
                    updateGroupLockUI();
                    renderPersonas();
                }
                
                // 修复：如果返回了新的 conversationId，更新 state
                if (multiResponse.conversationId && multiResponse.conversationId !== state.conversationId) {
                    state.conversationId = multiResponse.conversationId;
                    localStorage.setItem('conversationId', multiResponse.conversationId);
                }
            }
        } else {
            // 单聊：调用 /api/chat/send
            const selectedIds = ctx.activePersonaId ? [ctx.activePersonaId] : [];
            
            const response = await apiSendMessage(
                state.userId,
                state.conversationId,
                userInput,
                ctx.mode,
                selectedIds
            );

            // 只处理最新响应（防乱序）
            if (seq === state.requestSeq) {
                renderMessage('assistant', response.reply, response.timestamp, null, null, false, null);
                
                // Step 7: 处理单聊锁定状态
                if (response.selectionLocked !== undefined) {
                    state.isSingleSelectionLocked = response.selectionLocked;
                    state.lockedPersonaId = response.lockedPersonaId || null;
                    // 如果锁定，更新 activePersonaId 为锁定的人格
                    if (state.lockedPersonaId && state.activePersonaId !== state.lockedPersonaId) {
                        state.activePersonaId = state.lockedPersonaId;
                        renderPersonas();
                    }
                    updateSingleLockUI();
                }
                
                scrollToBottom();
            }
        }

    } catch (error) {
        console.error('Send message error:', error);
        if (seq === state.requestSeq) {
            showSystemMessage('发送失败: ' + error.message);
        }
    } finally {
        // 恢复交互
        if (seq === state.requestSeq) {
            state.isSending = false;
            state.isRequestPending = false; // Step 3: 清除请求 pending 状态
            updateSendingState(false);
            updateGroupLockUI(); // 更新群聊锁定 UI
            updateSingleLockUI(); // 更新单聊锁定 UI
            renderPersonas(); // 重新渲染以更新禁用状态
            messageInput.focus();
        }
    }
}

/**
 * 更新发送状态（禁用/启用交互）
 */
function updateSendingState(isSending) {
    // 禁用 persona 面板（仅在非锁定状态下禁用整个面板）
    // Step 3: 锁定状态下不禁用整个面板，只禁用选择功能
    if (isSending && !state.isGroupSelectionLocked) {
        personaPanel.classList.add('opacity-60', 'pointer-events-none');
    } else {
        personaPanel.classList.remove('opacity-60', 'pointer-events-none');
    }
    
    // 禁用重生成按钮
    initPersonasBtn.disabled = isSending;
    
    // 禁用/启用发送按钮和输入框
    if (sendBtn) {
    sendBtn.disabled = isSending;
    sendBtn.textContent = isSending ? '发送中...' : '发送';
    }
    
    if (messageInput) {
        messageInput.disabled = isSending;
        console.log('[updateSendingState] messageInput disabled:', isSending);
    }
    
    // 重新渲染 personas（更新禁用态样式）
    renderPersonas();
}

/**
 * Step 3: 更新群聊锁定 UI（显示/隐藏提示条）
 */
function updateGroupLockUI() {
    const isGroupChat = getChatMode() === "group";
    const shouldShowLock = isGroupChat && state.isGroupSelectionLocked;
    
    if (groupLockNotice) {
        if (shouldShowLock) {
            groupLockNotice.textContent = '群聊成员已固定，如需更换请开启新对话';
            groupLockNotice.classList.remove('hidden');
        } else {
            // 如果不是群聊锁定，检查单聊锁定
            if (getChatMode() !== "single" || !state.isSingleSelectionLocked) {
                groupLockNotice.classList.add('hidden');
            }
        }
    }
}

/**
 * 更新单聊锁定 UI
 */
function updateSingleLockUI() {
    const isSingleChat = getChatMode() === "single";
    const shouldShowLock = isSingleChat && state.isSingleSelectionLocked;
    
    // 使用同一个 groupLockNotice 元素，但显示不同的文案
    if (groupLockNotice) {
        if (shouldShowLock && state.lockedPersonaId) {
            const persona = state.personasById[state.lockedPersonaId];
            const displayName = persona?.displayName || persona?.mbti || state.lockedPersonaId;
            groupLockNotice.textContent = `单聊人格已固定为 ${displayName}，如需更换请开启新对话`;
            groupLockNotice.classList.remove('hidden');
        } else if (!isSingleChat || !shouldShowLock) {
            // 如果不是单聊或未锁定，隐藏提示（群聊锁定时会由 updateGroupLockUI 控制）
            if (getChatMode() !== "group" || !state.isGroupSelectionLocked) {
                groupLockNotice.classList.add('hidden');
            }
        }
    }
}

/**
 * 重置身份处理（登出）
 */
async function handleResetIdentity() {
    if (state.isSending) return;
    
    if (!confirm('确定要登出吗？这将清空当前会话。')) {
        return;
    }

    try {
        // 调用登出 API
        try {
            await fetch('/api/auth/logout', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                credentials: 'include'  // 包含Cookie，确保Session能够传递
            });
        } catch (error) {
            console.error('Logout API error:', error);
        }
        
        // 清空本地状态
        localStorage.removeItem('userId');
        localStorage.removeItem('conversationId');
        state.userId = null;
        state.conversationId = null;
        state.personas = [];
        state.selectedPersonaIds = [];
        state.activePersonaId = null;

        // 重定向到登录页
        window.location.href = '/login';
    } catch (error) {
        console.error('Reset identity error:', error);
        showSystemMessage('重置身份失败，请刷新页面重试');
    }
}
