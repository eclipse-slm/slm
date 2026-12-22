import {useI18n} from 'vue-i18n';
import ApiState from '@/api/apiState';
import type {AnsibleJobDTO} from '@/api/ansible-service/client';
import {useDeviceNamesStore} from '@/stores/deviceNamesStore';
import {useServiceInstancesStore} from '@/stores/serviceInstancesStore';
import {isServiceJob, jobAction, jobSubject} from '@/utils/jobName';

/** Readable names of jobs ("Install Docker") and of the devices they run on. */
export function useJobNames() {
    const {t} = useI18n();
    const devices = useDeviceNamesStore();
    const services = useServiceInstancesStore();

    function serviceName(job: AnsibleJobDTO): string | undefined {
        if (services.apiState === ApiState.INIT) {
            services.updateStore();
        }
        return services.services.find(service => service.id === job.correlation?.id)?.metaData?.service_name;
    }

    function jobTitle(job: AnsibleJobDTO): string {
        const action = jobAction(job);
        const name = isServiceJob(job) ? serviceName(job) : jobSubject(job);
        return name ? t(`jobs.action.${action}`, {name}) : t(`jobs.actionOnly.${isServiceJob(job) ? 'service.' : ''}${action}`);
    }

    /** Names of the devices, the id as long as a name is not known. */
    function deviceNames(job: AnsibleJobDTO): string[] {
        return (job.resourceIds ?? []).map(id => devices.nameOf(id) ?? id);
    }

    return {jobTitle, deviceNames};
}
