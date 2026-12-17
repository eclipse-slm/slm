<template>
  <div>
    <v-form
      v-model="validForm"
    >
      <v-list :opened="['Archive']">
        <!-- Codesys File !-->
        <v-list-group value="Archive">
          <template #activator="{props}">
            <v-list-item
              v-bind="props"
              title="Archive"
            />
          </template>
          <v-row>
            <v-col>
              <v-file-input
                v-model="uploadedArchiveFile"
                accept=".tar.gz,.tgz,.zip"
                label="Click here to select the archive (.tar.gz, .tgz or .zip)"
                auto-grow
                density="compact"
                variant="outlined"
                @update:model-value="onLoadArchiveFileClicked($event)"
              />
            </v-col>
            <v-spacer />
          </v-row>
          <v-row>
            <v-col>
              <v-btn
                :disabled="!hasArchive"
                :color="$vuetify.theme.themes.light.primary"
                @click="onDownloadArchiveClick()"
              >
                {{ localVersion.deploymentDefinition.archiveFilename || 'archive' }}
              </v-btn>
              <div
                v-if="localVersion.deploymentDefinition.sha256"
                class="text-caption mt-2"
              >
                SHA-256: {{ localVersion.deploymentDefinition.sha256 }}
              </div>
            </v-col>
          </v-row>
        </v-list-group>
      </v-list>
    </v-form>

    <!-- Navigation Buttons-->
    <v-card-actions>
      <v-btn
        variant="elevated"
        :color="$vuetify.theme.themes.light.colors.secondary"
        @click="onCancelButtonClicked()"
      >
        {{ $t('buttons.Back') }}
      </v-btn>
      <v-spacer />
      <v-btn
        variant="elevated"
        :color="$vuetify.theme.themes.light.colors.secondary"
        @click="onNextButtonClicked()"
      >
        {{ $t('buttons.Next') }}
      </v-btn>
    </v-card-actions>
  </div>
</template>

<script>
import serviceOfferingVersionStepMixin
  from '@/components/service_offerings/wizard_service_offering_version/serviceOfferingVersionStepMixin'
import 'vue-json-pretty/lib/styles.css'
import axios from 'axios'

export default {
    name: 'ServiceOfferingVersionWizardStep2DeploymentDefinitionFileArchive',
    components: {
    },
    mixins: [serviceOfferingVersionStepMixin],
    props: {
      editMode: {
        type: Boolean,
        default: false
      },
      serviceOfferingVersion: {
        type: Object,
        default: null
      },
      serviceVendorId: {
        type: String,
        default: null
      },
    },
    emits: ['step-canceled', 'step-completed', 'update:serviceOfferingVersion'],

    data () {
      return {
        stepNumber: 2,
        validForm: false,
        uploadedArchiveFile: null,
      }
    },
    computed: {
      hasArchive(){
        return this.localVersion.deploymentDefinition.archivePath && this.localVersion.deploymentDefinition.archivePath.length > 0;
      }
    },
    mounted() {
      if (this.editMode) {

      }
    },
    methods: {
      onCancelButtonClicked () {
        this.$emit('step-canceled', this.stepNumber)
      },
      onNextButtonClicked () {

        this.emitVersionUpdate()

        this.$emit('step-completed', this.stepNumber)
      },
      onLoadArchiveFileClicked (files) {
        if (!files) {
          this.localVersion.deploymentDefinition.uploadFile = 'No file chosen'
        } else {
          this.localVersion.deploymentDefinition.uploadFile = files;
          this.uploadedArchiveFile = files;
        }
      },
      onDownloadArchiveClick(){

        const serviceOfferingId = this.localVersion.serviceOfferingId;
        const serviceOfferingVersionId = this.localVersion.id;
        const fileName = this.localVersion.deploymentDefinition.archiveFilename || 'archive';
        axios.get(`/service-management/services/offerings/${serviceOfferingId}/versions/${serviceOfferingVersionId}/file/${fileName}`,
            {responseType: 'blob'}).then(response => {
          const url = window.URL.createObjectURL(new Blob([response.data]));
          const link = document.createElement('a');
          link.href = url;
          link.setAttribute('download', fileName);
          document.body.appendChild(link);
          link.click();
        });
      }
    },

  }
</script>
