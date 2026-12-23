export interface NavContext {
    roles: string[];
    isDeveloper: boolean;
}

export interface NavItem {
    id?: string;
    icon?: string;
    titleKey?: string;
    to?: string;
    group?: string;
    /** Defaults to true. */
    visible?: boolean | ((ctx: NavContext) => boolean);
    children?: NavItem[];
    /** Rendering hints consumed by the drawer components. */
    divider?: boolean;
    text?: boolean;
    subGroup?: boolean;
    goToChildOnClick?: number;
    /** Shown at the lower end of the menu. */
    bottom?: boolean;
}

export type ResolvedNavItem = Omit<NavItem, 'visible' | 'titleKey' | 'children'> & {
    title?: string;
    visible: boolean;
    children?: ResolvedNavItem[];
};

const isAdmin = (ctx: NavContext) => ctx.roles.includes('slm-admin');

export const defaultNavigation: NavItem[] = [
    {
        id: 'main-menu-divider-overview',
        titleKey: 'drawer.group.overview',
        divider: true,
        visible: true,
    },
    {
        id: 'main-menu-button-dashboard',
        icon: 'mdi-view-dashboard-outline',
        titleKey: 'drawer.section.dashboard.title',
        to: '/dashboard',
        visible: true,
    },
    {
        id: 'main-menu-button-jobs',
        icon: 'mdi-format-list-checks',
        titleKey: 'drawer.section.jobs.title',
        to: '/jobs',
        visible: true,
    },
    {
        id: 'main-menu-divider-resources',
        titleKey: 'drawer.group.infrastructure',
        divider: true,
        visible: true,
    },
    {
        id: 'main-menu-button-resources',
        icon: 'mdi-monitor',
        titleKey: 'drawer.section.resources.devices.title',
        group: '/resources',
        visible: true,
        goToChildOnClick: 0,
        children: [
            {
                id: 'main-menu-button-resource-instances',
                titleKey: 'drawer.section.resources.devices.instances.title',
                icon: 'mdi-monitor-multiple',
                to: 'instances',
                visible: true,
            },
            {
                id: 'main-menu-button-resource-types',
                titleKey: 'drawer.section.resources.devices.types.title',
                icon: 'mdi-cube-outline',
                to: 'types',
                visible: true,
            },
        ],
    },
    {
        id: 'main-menu-button-clusters',
        icon: 'mdi-server-network',
        titleKey: 'drawer.section.resources.clusters.title',
        to: '/clusters',
        visible: true,
    },
    {
        id: 'main-menu-button-discovery',
        icon: 'mdi-radar',
        titleKey: 'drawer.section.resources.discovery.title',
        group: '/discovery',
        to: '/discovery/inbox',
        visible: true,
        goToChildOnClick: 0,
        children: [
            {
                id: 'main-menu-button-discovery-inbox',
                titleKey: 'drawer.section.resources.discovery.inbox.title',
                icon: 'mdi-tray-full',
                to: 'inbox',
                visible: true,
            },
            {
                id: 'main-menu-button-discovery-jobs',
                titleKey: 'drawer.section.resources.discovery.jobs.title',
                icon: 'mdi-magnify-scan',
                to: 'jobs',
                visible: true,
            },
            {
                id: 'main-menu-button-discovery-drivers',
                titleKey: 'drawer.section.resources.discovery.drivers.title',
                icon: 'mdi-connection',
                to: 'drivers',
                visible: true,
            },
        ],
    },
    {
        id: 'main-menu-divider-services',
        titleKey: 'drawer.group.applications',
        divider: true,
        visible: true,
    },
    {
        id: 'main-menu-button-service-offering',
        icon: 'mdi-storefront-outline',
        titleKey: 'drawer.section.services.serviceOfferings.title',
        to: '/services/offerings',
        visible: true,
    },
    {
        id: 'main-menu-button-service-instances',
        icon: 'mdi-apps',
        titleKey: 'drawer.section.services.services.title',
        to: '/services/instances',
        visible: true,
    },
    {
        id: 'main-menu-button-service-rollouts',
        icon: 'mdi-arrow-up-circle-outline',
        titleKey: 'drawer.section.services.rollouts.title',
        to: '/services/rollouts',
        visible: true,
    },
    {
        id: 'main-menu-button-service-vendors',
        icon: 'mdi-briefcase-outline',
        titleKey: 'drawer.section.services.serviceVendor.title',
        to: '/services/vendors',
        visible: ctx => ctx.isDeveloper,
    },
    {
        id: 'main-menu-divider-automation',
        titleKey: 'drawer.group.automation',
        divider: true,
        visible: true,
    },
    {
        id: 'main-menu-button-change-requests',
        icon: 'mdi-source-pull',
        titleKey: 'drawer.section.services.changeRequests.title',
        to: '/change-requests',
        visible: true,
    },
    {
        id: 'main-menu-button-autonomy-policies',
        icon: 'mdi-shield-half-full',
        titleKey: 'drawer.section.services.autonomyPolicies.title',
        to: '/services/autonomy-policies',
        visible: true,
    },
    {
        id: 'main-menu-divider-admin',
        titleKey: 'drawer.group.administration',
        divider: true,
        visible: isAdmin,
    },
    {
        id: 'main-menu-button-admin',
        icon: 'mdi-cog-outline',
        titleKey: 'drawer.section.admin.title',
        group: '/admin',
        to: '/admin',
        visible: isAdmin,
        children: [
            {
                id: 'main-menu-button-admin-components',
                titleKey: 'drawer.section.admin.components.title',
                icon: 'mdi-view-module-outline',
                to: 'components',
                visible: isAdmin,
            },
            {
                id: 'main-menu-button-admin-service-categories',
                titleKey: 'drawer.section.admin.service-categories.title',
                icon: 'mdi-shape-outline',
                to: 'service-categories',
                visible: isAdmin,
            },
            {
                id: 'main-menu-button-admin-service-vendors',
                titleKey: 'drawer.section.admin.service-vendors.title',
                icon: 'mdi-briefcase-outline',
                to: 'service-vendors',
                visible: isAdmin,
            },
            {
                id: 'main-menu-button-admin-capabilities',
                titleKey: 'drawer.section.admin.capabilities.title',
                icon: 'mdi-puzzle-outline',
                to: 'capabilities',
                visible: isAdmin,
            },
            {
                id: 'main-menu-button-admin-profilers',
                titleKey: 'drawer.section.admin.profilers.title',
                icon: 'mdi-file-search-outline',
                to: 'profilers',
                visible: isAdmin,
            },
            {
                id: 'main-menu-button-admin-production-windows',
                titleKey: 'drawer.section.admin.production-windows.title',
                icon: 'mdi-calendar-clock',
                to: 'production-windows',
                visible: isAdmin,
            },
            {
                id: 'main-menu-button-admin-ansible-service',
                titleKey: 'drawer.section.admin.ansible-service.title',
                icon: 'mdi-ansible',
                to: 'ansible-service',
                visible: isAdmin,
            },
            {
                id: 'main-menu-button-admin-change-management',
                titleKey: 'drawer.section.admin.change-management.title',
                icon: 'mdi-shield-check-outline',
                to: 'change-management',
                visible: isAdmin,
            },
            {
                id: 'main-menu-button-admin-users',
                titleKey: 'drawer.section.admin.users.title',
                icon: 'mdi-account-cog-outline',
                to: 'users',
                visible: isAdmin,
            },
        ],
    },
    {
        id: 'main-menu-divider-about',
        divider: true,
        bottom: true,
        visible: true,
    },
    {
        id: 'main-menu-button-about',
        bottom: true,
        icon: 'mdi-information-outline',
        titleKey: 'drawer.section.about.title',
        to: '/about',
        visible: true,
    },
];

export function resolveNavItems(
    items: NavItem[],
    ctx: NavContext,
    t: (key: string) => string,
): ResolvedNavItem[] {
    return items.map(({titleKey, visible, children, ...rest}) => ({
        ...rest,
        title: titleKey === undefined ? undefined : t(titleKey),
        visible: typeof visible === 'function' ? visible(ctx) : (visible ?? true),
        children: children ? resolveNavItems(children, ctx, t) : undefined,
    }));
}

/** Path an entry leads to; a group leads to its own page or, without one, to one of its children. */
export function navItemPath(item: ResolvedNavItem): string | undefined {
    if (item.to) {
        return item.to;
    }
    const children = (item.children ?? []).filter(child => child.visible && child.to);
    const child = children[item.goToChildOnClick ?? 0] ?? children[0];
    return child ? navChildPath(item, child) : undefined;
}

export function navChildPath(parent: ResolvedNavItem, child: ResolvedNavItem): string {
    return child.to?.startsWith('/') ? child.to : `${parent.group}/${child.to}`;
}

/** Whether the page belongs to the entry; subpages count, e.g. /jobs/42 to /jobs. */
export function isNavItemActive(item: ResolvedNavItem, path: string): boolean {
    const base = item.group ?? item.to;
    return base !== undefined && (path === base || path.startsWith(`${base}/`));
}

/** Drops invisible entries and headings of groups without a visible entry. */
export function visibleNavItems(items: ResolvedNavItem[]): ResolvedNavItem[] {
    const visible = items.filter(item => item.visible);
    return visible.filter((item, i) => !item.divider || (visible[i + 1] !== undefined && !visible[i + 1].divider));
}
