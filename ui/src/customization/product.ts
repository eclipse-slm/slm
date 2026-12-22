/** Hook for consumers: shadow this file to name the variant of the product on the page "About SLM". */
export interface ProductInfo {
    name: string;
    variant: string;
    /** Further components with a version, e.g. of an extension. */
    components?: {name: string, version: () => Promise<string | undefined>}[];
}

const product: ProductInfo = {
    name: 'Service Lifecycle Management',
    variant: 'Open Source',
};

export default product;
