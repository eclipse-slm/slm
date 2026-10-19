package org.eclipse.slm.resource_management.features.profiler;

import com.fasterxml.jackson.core.JsonProcessingException;
import org.eclipse.slm.awx.client.AwxClient;
import org.eclipse.slm.awx.client.AwxCredential;
import org.eclipse.slm.awx.client.AwxProjectUpdateFailedException;
import org.eclipse.slm.awx.client.observer.*;
import org.eclipse.slm.awx.model.ExtraVars;
import org.eclipse.slm.awx.model.JobTemplate;
import org.eclipse.slm.awx.model.Survey;
import org.eclipse.slm.awx.model.SurveyItem;
import org.eclipse.slm.awx.model.SurveyItemType;
import org.eclipse.slm.resource_management.common.actions.ActionParameter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import javax.net.ssl.SSLException;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Component
public class ProfilerService implements IAwxJobObserverListener {
    private static final Logger LOG = LoggerFactory.getLogger(ProfilerService.class);

    private final ProfilerJpaRepository profilerJpaRepository;
    private final AwxClient awxClient;
    private final AwxJobExecutor awxJobExecutor;

    @Value("${awx.default-execution-environment}")
    private String defaultExecutionEnvironment;

    public ProfilerService(
            ProfilerJpaRepository profilerJpaRepository, 
            AwxClient awxClient,
            AwxJobExecutor awxJobExecutor
    ) {
        this.profilerJpaRepository = profilerJpaRepository;
        this.awxClient = awxClient;
        this.awxJobExecutor = awxJobExecutor;
    }

    public Profiler createProfiler(Profiler profiler) {
        if(isProfilerActionAnsibleAction(profiler)) {
            AnsibleAction awxProfilerAction = (AnsibleAction) profiler.getAction();
            try {
                var jobTemplateCredentialNames = List.of("Consul", "HashiCorp Vault");
                JobTemplate jobTemplate = awxClient.createJobTemplateAndAddExecuteRoleToDefaultTeam(
                        awxProfilerAction.getRepo(),
                        awxProfilerAction.getRef(),
                        awxProfilerAction.getPlaybook(),
                        jobTemplateCredentialNames,
                        defaultExecutionEnvironment);

                List<SurveyItem> params = toSurveyItems(awxProfilerAction.getParameter());
                if(params != null) {
                    awxClient.createSurvey(
                            jobTemplate.getId(),
                            new Survey(
                                    "Survey",
                                    "Survey for "+jobTemplate.getName(),
                                    params
                            )
                    );
                    awxClient.enableSurvey(jobTemplate.getId());
                }
            } catch (AwxProjectUpdateFailedException | SSLException | JsonProcessingException e) {
                LOG.error("Failed to clone AWX Project from " + awxProfilerAction.getRepo() + " - " + awxProfilerAction.getRef());
            }
        }

        var newProfiler = profilerJpaRepository.save(profiler);
        return newProfiler;
    }

    public List<Profiler> getProfiler() {
        return profilerJpaRepository.findAll();
    }

    public Optional<Profiler> getProfiler(UUID profilerId) {
        return profilerJpaRepository.findById(profilerId);
    }

    public void runAllProfilerAction(JwtAuthenticationToken jwtAuthenticationToken) {
        List<Profiler> profiler = getProfiler();

        profiler.stream().forEach(pr -> {
            runProfilerAction(pr.getId(), jwtAuthenticationToken);
        });
    }
    public void runProfilerAction(UUID profilerId, JwtAuthenticationToken jwtAuthenticationToken) {
        Optional<Profiler> optionalProfiler = getProfiler(profilerId);

        if(optionalProfiler.isEmpty())
            return;

        Profiler profiler = optionalProfiler.get();

        if(isProfilerActionAnsibleAction(profiler)) {
            AnsibleAction action = (AnsibleAction) profiler.getAction();

            int awxJobId = awxJobExecutor.executeJob(
                    new AwxCredential(jwtAuthenticationToken),
                    action.getRepo(),
                    action.getRef(),
                    action.getPlaybook(),
                    new ExtraVars(new HashMap<>())
            );
        }
    }

    public void deleteProfiler(UUID profilerId) {
        Optional<Profiler> optionalProfiler = profilerJpaRepository.findById(profilerId);

        if(optionalProfiler.isEmpty())
            return;

        Profiler profiler = optionalProfiler.get();

        if (profiler.getAction() instanceof AnsibleAction) {
            AnsibleAction awxCapabilityAction = (AnsibleAction) profiler.getAction();
            awxClient.deleteJobTemplate(
                    awxCapabilityAction.getRepo(),
                    awxCapabilityAction.getRef(),
                    awxCapabilityAction.getPlaybook()
            );

            awxClient.deleteProject(
                    awxCapabilityAction.getRepo(),
                    awxCapabilityAction.getRef()
            );
        }

        profilerJpaRepository.deleteById(profilerId);
    }

    private Boolean isProfilerActionAnsibleAction(Profiler profiler) {
        return profiler.getAction() instanceof AnsibleAction;
    }

    // Temporary bridge until the AWX registration is removed (plan 2, task 6).
    private static List<SurveyItem> toSurveyItems(List<ActionParameter> parameters) {
        if (parameters == null) {
            return null;
        }
        return parameters.stream()
                .map(p -> new SurveyItem(SurveyItemType.valueOf(p.getType().name()), p.getQuestionName(),
                        p.getQuestionDescription(), p.getVariable(), p.getChoices(), p.getMin(), p.getMax(),
                        p.getRequired(), p.getDefault()))
                .toList();
    }

    @Override
    public void onJobStateChanged(AwxJobObserver sender, JobState newState) {
        
    }

    @Override
    public void onJobStateFinished(AwxJobObserver sender, JobFinalState finalState) {

    }
}
