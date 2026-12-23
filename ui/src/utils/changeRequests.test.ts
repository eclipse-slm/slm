import {describe, expect, it} from 'vitest'
import type {ChangeRequest, MyPermissions, RiskClass} from '@/api/service-management/client'
import {
    changedResource,
    changeSummary,
    isChangeRequestRequired,
    approvalProgressText,
    availableActions,
    decisionBlocker,
    changeRequestTarget,
    diffLines,
    humanApprovalCount,
    isApprover,
    riskClassTone,
    riskClassLabel,
} from '@/utils/changeRequests'

const riskClasses: RiskClass[] = [
    {level: 0, name: 'Trivial'},
    {level: 1, name: 'Low'},
    {level: 2, name: 'Medium'},
    {level: 3, name: 'High'},
]

const approver: MyPermissions = {agent: false, operator: false, admin: false, approvableRiskClasses: [1, 2, 3]}
const operator: MyPermissions = {agent: false, operator: true, admin: false, approvableRiskClasses: []}
const agent: MyPermissions = {agent: true, operator: false, admin: false, approvableRiskClasses: [1, 2, 3]}
const admin: MyPermissions = {agent: false, operator: false, admin: true, approvableRiskClasses: []}

function request(overrides: Partial<ChangeRequest> = {}): ChangeRequest {
    return {
        id: 'cr-1',
        title: 'Update nginx',
        state: 'SUBMITTED',
        riskClass: 2,
        requiredApprovals: 2,
        requester: {subject: 'requester', name: 'Req', type: 'HUMAN'},
        approvals: [],
        ...overrides,
    }
}

describe('availableActions', () => {
    it('offers approve and reject to an approver of the class', () => {
        const actions = availableActions(request(), approver, 'me', null, riskClasses)
        expect(actions.approve).toBe(true)
        expect(actions.reject).toBe(true)
        expect(actions.raiseTo).toEqual([3])
        expect(actions.withdraw).toBe(false)
        expect(actions.execute).toBe(false)
    })

    it('never lets the requester decide on their own request', () => {
        const actions = availableActions(request(), approver, 'requester', null, riskClasses)
        expect(actions.approve).toBe(false)
        expect(actions.reject).toBe(false)
        expect(actions.withdraw).toBe(true)
    })

    it('hides approve after the user already decided', () => {
        const cr = request({approvals: [{approverType: 'HUMAN', approverRef: 'me', decision: 'APPROVED'}]})
        expect(availableActions(cr, approver, 'me').approve).toBe(false)
    })

    it('never lets agents decide, execute or confirm reviews', () => {
        expect(availableActions(request(), agent, 'bot').approve).toBe(false)
        const approved = request({state: 'APPROVED', reviewStatus: 'PENDING'})
        const actions = availableActions(approved, {...agent, operator: true}, 'bot')
        expect(actions.execute).toBe(false)
        expect(actions.confirmReview).toBe(false)
    })

    it('needs the risk class among the approvable ones', () => {
        expect(availableActions(request({riskClass: 0}), approver, 'me').approve).toBe(false)
    })

    it('only decides submitted requests', () => {
        for (const state of ['DRAFT', 'APPROVED', 'REJECTED', 'EXECUTING', 'SUCCEEDED'] as const) {
            expect(availableActions(request({state}), approver, 'me').approve).toBe(false)
        }
    })

    it('offers execute to operators for approved requests unless they run on approval', () => {
        const approved = request({state: 'APPROVED'})
        expect(availableActions(approved, operator, 'op').execute).toBe(true)
        expect(availableActions(approved, admin, 'adm').execute).toBe(true)
        expect(availableActions(approved, approver, 'me').execute).toBe(false)
        expect(availableActions(approved, operator, 'op', {executeOnApproval: true}).execute).toBe(false)
        expect(availableActions(request({state: 'SUBMITTED'}), operator, 'op').execute).toBe(false)
    })

    it('lets the requester or an admin withdraw open requests and submit drafts', () => {
        expect(availableActions(request({state: 'DRAFT'}), approver, 'requester').submit).toBe(true)
        expect(availableActions(request({state: 'DRAFT'}), approver, 'me').submit).toBe(false)
        expect(availableActions(request({state: 'APPROVED'}), admin, 'adm').withdraw).toBe(true)
        expect(availableActions(request({state: 'EXECUTING'}), admin, 'adm').withdraw).toBe(false)
        expect(availableActions(request({state: 'SUBMITTED'}), approver, 'me').withdraw).toBe(false)
    })

    it('offers to confirm a pending review to approvers of the class', () => {
        const cr = request({state: 'SUCCEEDED', reviewStatus: 'PENDING'})
        expect(availableActions(cr, approver, 'me').confirmReview).toBe(true)
        expect(availableActions({...cr, reviewStatus: 'CONFIRMED'}, approver, 'me').confirmReview).toBe(false)
        expect(availableActions(cr, operator, 'op').confirmReview).toBe(false)
        expect(availableActions(cr, approver, 'requester').confirmReview).toBe(false)
    })

    it('offers the review of an emergency change to other administrators only', () => {
        const cr = request({state: 'SUCCEEDED', reviewStatus: 'PENDING', type: 'EMERGENCY'})
        expect(availableActions(cr, admin, 'me').confirmReview).toBe(true)
        expect(availableActions(cr, admin, 'requester').confirmReview).toBe(false)
        expect(availableActions(cr, approver, 'me').confirmReview).toBe(false)
    })

    it('offers nothing without permissions or for archived requests', () => {
        expect(availableActions(request(), null, 'me').approve).toBe(false)
        expect(availableActions(request({archived: true}), approver, 'me').approve).toBe(false)
        expect(availableActions(null, approver, 'me').approve).toBe(false)
    })
})

describe('approvals', () => {
    it('counts distinct persons only', () => {
        const cr = request({
            approvals: [
                {approverType: 'HUMAN', approverRef: 'a', decision: 'APPROVED'},
                {approverType: 'HUMAN', approverRef: 'a', decision: 'APPROVED'},
                {approverType: 'POLICY', approverRef: 'rule', decision: 'APPROVED'},
                {approverType: 'HUMAN', approverRef: 'b', decision: 'REJECTED'},
            ],
        })
        expect(humanApprovalCount(cr)).toBe(1)
        expect(approvalProgressText(cr)).toBe('1 of 2 approvals')
    })

    it('names a policy approval and singular counts', () => {
        expect(approvalProgressText(request({
            requiredApprovals: 0,
            approvals: [{approverType: 'POLICY', approverRef: 'auto-approve', decision: 'APPROVED'}],
        }))).toBe('Approved by policy (auto-approve)')
        expect(approvalProgressText(request({requiredApprovals: 1}))).toBe('0 of 1 approval')
        expect(approvalProgressText(request({requiredApprovals: 0}))).toBe('No approval required')
    })
})

describe('presentation', () => {
    it('labels and colours risk classes', () => {
        expect(riskClassLabel(2, riskClasses)).toBe('2 · Medium')
        expect(riskClassLabel(7, riskClasses)).toBe('Class 7')
        expect(riskClassLabel(undefined, riskClasses)).toBe('–')
        expect(riskClassTone(3, riskClasses)).toBe('error')
        expect(riskClassTone(0, riskClasses)).toBe('success')
    })

    it('describes the target', () => {
        const cr = request({targetResourceId: 'aaaaaaaa-1111', targetServiceInstanceId: 'bbbbbbbb-2222'})
        expect(changeRequestTarget(cr)).toBe('bbbbbbbb @ aaaaaaaa')
        expect(changeRequestTarget(cr, () => 'host-1', () => 'nginx')).toBe('nginx @ host-1')
        expect(changeRequestTarget(request())).toBe('–')
    })

    it('classifies diff lines', () => {
        expect(diffLines('--- a\n+++ b\n@@ -1 +1 @@\n-old\n+new\n same').map(l => l.kind))
            .toEqual(['meta', 'meta', 'hunk', 'del', 'add', 'ctx'])
        expect(diffLines(undefined)).toEqual([])
    })

    it('treats users with approvable classes as approvers, never agents', () => {
        expect(isApprover(approver)).toBe(true)
        expect(isApprover(agent)).toBe(false)
        expect(isApprover(operator)).toBe(false)
    })
})

describe('isChangeRequestRequired', () => {
    const error = (status: number, headers: Record<string, unknown>) => ({response: {status, headers}})

    it('recognises the change control rejection by status and header', () => {
        expect(isChangeRequestRequired(error(409, {'slm-change-request-required': 'true'}))).toBe(true)
    })

    it('ignores other conflicts and other errors', () => {
        expect(isChangeRequestRequired(error(409, {}))).toBe(false)
        expect(isChangeRequestRequired(error(403, {'slm-change-request-required': 'true'}))).toBe(false)
        expect(isChangeRequestRequired(new Error('network'))).toBe(false)
        expect(isChangeRequestRequired(null)).toBe(false)
    })
})

describe('changeSummary', () => {
    it('names service, target and versions', () => {
        expect(changeSummary(request({action: 'UPDATE'}), {service: 'Grafana', target: 'edge-1', from: '1.0', to: '2.0'}))
            .toBe('Updates Grafana on edge-1 from version 1.0 to version 2.0.')
        expect(changeSummary(request({action: 'UNDEPLOY'}), {service: 'Grafana', target: 'edge-1', from: '1.0'}))
            .toBe('Removes Grafana on edge-1.')
    })

    it('leaves out what is not known', () => {
        expect(changeSummary(request({action: 'DEPLOY'}), {})).toBe('Deploys a service.')
    })

    it('has a text for jobs on devices', () => {
        expect(changeSummary(request({action: 'FIRMWARE_UPDATE'}), {target: 'edge-1'})).toBe('Updates the firmware on edge-1.')
        expect(changeSummary(request({action: 'RESOURCE_JOB'}), {target: 'edge-1'})).toBe('Runs a job on edge-1.')
    })

    it('finds device and kind of job of a changed setting', () => {
        expect(changedResource('resource.4711.FIRMWARE_UPDATE')).toEqual({id: '4711', kind: 'FIRMWARE_UPDATE'})
        expect(changedResource('option.port')).toBeNull()
    })
})

describe('decisionBlocker', () => {
    it('tells why a person cannot decide', () => {
        expect(decisionBlocker(request(), approver, 'me')).toBeUndefined()
        expect(decisionBlocker(request(), approver, 'requester')).toBe('own')
        expect(decisionBlocker(request({approvals: [{approverType: 'HUMAN', approverRef: 'me', decision: 'APPROVED'}]}), approver, 'me')).toBe('decided')
        expect(decisionBlocker(request(), operator, 'me')).toBe('role')
        expect(decisionBlocker(request(), agent, 'me')).toBe('agent')
        expect(decisionBlocker(request({state: 'APPROVED'}), operator, 'me')).toBeUndefined()
    })
})
