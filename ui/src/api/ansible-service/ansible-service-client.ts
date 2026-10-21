import {JobsApi} from "@/api/ansible-service/client";


class AnsibleServiceClient {

    api = "/ansible-service";

    jobsApi = new JobsApi(undefined, this.api);

}


export default new AnsibleServiceClient();
