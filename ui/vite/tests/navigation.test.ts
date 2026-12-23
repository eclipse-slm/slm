import { describe, expect, it } from 'vitest'
import { defaultNavigation, isNavItemActive, navItemPath, resolveNavItems, visibleNavItems } from '@/app/navigation'
import customizeNavigation from '@/customization/customizeNavigation'

describe('navigation', () => {
  it('translates titleKey and evaluates visible', () => {
    const r = resolveNavItems(defaultNavigation, { roles: [], isDeveloper: false }, k => `T:${k}`)
    expect(r[1]).toMatchObject({ id: 'main-menu-button-dashboard', title: 'T:drawer.section.dashboard.title', visible: true })
    expect(r.find(i => i.group === '/admin')!.visible).toBe(false)
  })

  it('shows admin entries for slm-admin', () => {
    const r = resolveNavItems(defaultNavigation, { roles: ['slm-admin'], isDeveloper: false }, k => k)
    expect(r.find(i => i.group === '/admin')!.children!.every(c => c.visible)).toBe(true)
  })

  it('defaults visible to true', () => {
    expect(resolveNavItems([{ titleKey: 'x' }], { roles: [], isDeveloper: false }, k => k)[0].visible).toBe(true)
  })

  it('keeps the original tree for an admin developer', () => {
    const r = resolveNavItems(defaultNavigation, { roles: ['slm-admin'], isDeveloper: true }, k => k)
    const shape = (items: typeof r): unknown[] =>
      items.map(i => [i.id, i.to, i.children ? shape(i.children) : undefined])
    expect(shape(r)).toEqual([
      ['main-menu-divider-overview', undefined, undefined],
      ['main-menu-button-dashboard', '/dashboard', undefined],
      ['main-menu-button-jobs', '/jobs', undefined],
      ['main-menu-divider-resources', undefined, undefined],
      ['main-menu-button-resources', undefined, [
        ['main-menu-button-resource-instances', 'instances', undefined],
        ['main-menu-button-resource-types', 'types', undefined],
      ]],
      ['main-menu-button-clusters', '/clusters', undefined],
      ['main-menu-button-discovery', '/discovery/inbox', [
        ['main-menu-button-discovery-inbox', 'inbox', undefined],
        ['main-menu-button-discovery-jobs', 'jobs', undefined],
        ['main-menu-button-discovery-drivers', 'drivers', undefined],
      ]],
      ['main-menu-divider-services', undefined, undefined],
      ['main-menu-button-service-offering', '/services/offerings', undefined],
      ['main-menu-button-service-instances', '/services/instances', undefined],
      ['main-menu-button-service-rollouts', '/services/rollouts', undefined],
      ['main-menu-button-service-vendors', '/services/vendors', undefined],
      ['main-menu-divider-automation', undefined, undefined],
      ['main-menu-button-change-requests', '/change-requests', undefined],
      ['main-menu-button-autonomy-policies', '/services/autonomy-policies', undefined],
      ['main-menu-divider-admin', undefined, undefined],
      ['main-menu-button-admin', '/admin', [
        ['main-menu-button-admin-components', 'components', undefined],
        ['main-menu-button-admin-service-categories', 'service-categories', undefined],
        ['main-menu-button-admin-service-vendors', 'service-vendors', undefined],
        ['main-menu-button-admin-capabilities', 'capabilities', undefined],
        ['main-menu-button-admin-profilers', 'profilers', undefined],
        ['main-menu-button-admin-production-windows', 'production-windows', undefined],
        ['main-menu-button-admin-ansible-service', 'ansible-service', undefined],
        ['main-menu-button-admin-change-management', 'change-management', undefined],
        ['main-menu-button-admin-users', 'users', undefined],
      ]],
      ['main-menu-divider-about', undefined, undefined],
      ['main-menu-button-about', '/about', undefined],
    ])
    expect(r.find(i => i.id === 'main-menu-button-clusters')!.visible).toBe(true)
  })

  it('uses every id once', () => {
    const ids = (items: typeof defaultNavigation): unknown[] => items.flatMap(i => [i.id, ...ids(i.children ?? [])])
    const all = ids(defaultNavigation)
    expect(new Set(all).size).toBe(all.length)
  })

  it('leads a group to its own page or to its child', () => {
    const r = resolveNavItems(defaultNavigation, { roles: ['slm-admin'], isDeveloper: true }, k => k)
    const path = (id: string) => navItemPath(r.find(i => i.id === id)!)
    expect(path('main-menu-button-resources')).toBe('/resources/instances')
    expect(path('main-menu-button-admin')).toBe('/admin')
  })

  it('marks an entry as active for its subpages only', () => {
    expect(isNavItemActive({ to: '/jobs', visible: true }, '/jobs/42')).toBe(true)
    expect(isNavItemActive({ to: '/jobs', visible: true }, '/jobs-archive')).toBe(false)
  })

  it('drops headings without entries', () => {
    const items = [{ divider: true, title: 'a', visible: true }, { id: 'x', visible: false }, { divider: true, title: 'b', visible: true }, { id: 'y', visible: true }]
    expect(visibleNavItems(items).map(i => i.title ?? i.id)).toEqual(['b', 'y'])
  })

  it('customizeNavigation is the identity by default', () => {
    expect(customizeNavigation(defaultNavigation)).toBe(defaultNavigation)
  })
})
