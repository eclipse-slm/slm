import {beforeEach, describe, expect, it, vi} from 'vitest'

const api = vi.hoisted(() => ({getChangeLogEntries: vi.fn(), verifyChangeLog: vi.fn()}))
vi.mock('@/api/service-management/service-management-client', () => ({
    default: {serviceInstanceChangeLogApi: api},
}))

import {actionColor, actorLabel, loadChangeLogPage, numberHeader, verifyChangeLog, versionChange} from '@/utils/changeLog'

const entry = (over: object = {}, origin = 'SLM') => ({sequence: 1, origin, entry: {action: 'DEPLOY', ...over}}) as never

describe('changeLog utils', () => {
    beforeEach(() => vi.resetAllMocks())

    it('reads numeric headers case-insensitively and ignores garbage', () => {
        expect(numberHeader({'x-next-cursor': '42'}, 'X-Next-Cursor')).toBe(42)
        expect(numberHeader({}, 'X-Next-Cursor')).toBeNull()
        expect(numberHeader({'x-next-cursor': 'abc'}, 'X-Next-Cursor')).toBeNull()
        expect(numberHeader(undefined, 'X-Next-Cursor')).toBeNull()
    })

    it('asks for the newest entries first and reports cursor and total', async () => {
        api.getChangeLogEntries.mockResolvedValue({data: [{sequence: 9}], headers: {'x-next-cursor': '9', 'x-total-count': '30'}})
        const page = await loadChangeLogPage('i1', 12, 5)
        expect(api.getChangeLogEntries).toHaveBeenCalledWith('i1', 5, 12, 'desc')
        expect(page).toEqual({entries: [{sequence: 9}], nextCursor: 9, total: 30})
    })

    it('has no next cursor on the last page and falls back to the page size as total', async () => {
        api.getChangeLogEntries.mockResolvedValue({data: [{sequence: 2}, {sequence: 1}], headers: {}})
        const page = await loadChangeLogPage('i1')
        expect(api.getChangeLogEntries).toHaveBeenCalledWith('i1', 20, undefined, 'desc')
        expect(page.nextCursor).toBeNull()
        expect(page.total).toBe(2)
    })

    it('verifies the chain', async () => {
        api.verifyChangeLog.mockResolvedValue({data: {valid: false}})
        expect(await verifyChangeLog('i1')).toBe(false)
        api.verifyChangeLog.mockResolvedValue({data: {valid: true}})
        expect(await verifyChangeLog('i1')).toBe(true)
    })

    it('labels actor and version change', () => {
        expect(actorLabel(entry({actor: {type: 'HUMAN', subject: 'u1', source: 'slm'}}))).toBe('HUMAN u1 (slm)')
        expect(actorLabel(entry())).toBe('')
        expect(versionChange(entry({fromVersion: '1.0.0', toVersion: '1.1.0'}))).toBe('1.0.0 → 1.1.0')
        expect(versionChange(entry({toVersion: '1.0.0'}))).toBe('→ 1.0.0')
        expect(versionChange(entry())).toBe('')
    })

    it('colours failures red, SLM operations primary and device entries neutral', () => {
        expect(actionColor(entry({details: {result: 'FAILED'}}))).toBe('error')
        expect(actionColor(entry({details: {completionError: 'X'}}))).toBe('error')
        expect(actionColor(entry({details: {result: 'SUCCESSFUL'}}))).toBe('primary')
        expect(actionColor(entry({}, 'EXTERNAL'))).toBe('secondary')
    })
})
