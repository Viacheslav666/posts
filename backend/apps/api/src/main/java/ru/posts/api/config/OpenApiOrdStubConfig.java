package ru.posts.api.config;

import java.util.List;
import java.util.UUID;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import ru.posts.api.auth.ClientRequestContext;
import ru.posts.api.error.NotImplementedException;
import ru.posts.api.ord.OrdService;
import ru.posts.api.web.dto.common.CursorPage;
import ru.posts.api.web.dto.ord.OrdDtos;

/** Stub so openapi profile can boot OrdController. */
@Configuration
@Profile("openapi")
public class OpenApiOrdStubConfig {

    @Bean
    OrdService ordService() {
        return new OrdService() {
            @Override
            public CursorPage.OrdConnectionPage listConnections(UUID userId, UUID workspaceId) {
                return new CursorPage.OrdConnectionPage(List.of(), null, false);
            }

            @Override
            public OrdDtos.OrdConnection upsertConnection(
                    UUID userId,
                    UUID workspaceId,
                    OrdDtos.OrdProviderCode provider,
                    OrdDtos.UpsertOrdConnectionRequest request,
                    ClientRequestContext ctx) {
                throw new NotImplementedException("openapi");
            }

            @Override
            public OrdDtos.OrdConnectionTestResponse testConnection(
                    UUID userId, UUID workspaceId, OrdDtos.OrdProviderCode provider, ClientRequestContext ctx) {
                throw new NotImplementedException("openapi");
            }

            @Override
            public CursorPage.OrdContractorPage listContractors(UUID userId, UUID workspaceId) {
                return new CursorPage.OrdContractorPage(List.of(), null, false);
            }

            @Override
            public OrdDtos.OrdContractor createContractor(
                    UUID userId,
                    UUID workspaceId,
                    OrdDtos.CreateOrdContractorRequest request,
                    ClientRequestContext ctx) {
                throw new NotImplementedException("openapi");
            }

            @Override
            public OrdDtos.OrdContractor getContractor(UUID userId, UUID workspaceId, UUID contractorId) {
                throw new NotImplementedException("openapi");
            }

            @Override
            public OrdDtos.OrdContractor updateContractor(
                    UUID userId,
                    UUID workspaceId,
                    UUID contractorId,
                    OrdDtos.UpdateOrdContractorRequest request,
                    ClientRequestContext ctx) {
                throw new NotImplementedException("openapi");
            }

            @Override
            public CursorPage.OrdContractPage listContracts(UUID userId, UUID workspaceId) {
                return new CursorPage.OrdContractPage(List.of(), null, false);
            }

            @Override
            public OrdDtos.OrdContract createContract(
                    UUID userId, UUID workspaceId, OrdDtos.CreateOrdContractRequest request, ClientRequestContext ctx) {
                throw new NotImplementedException("openapi");
            }

            @Override
            public List<OrdDtos.DictionaryKktuItem> searchKktu(String q) {
                return List.of();
            }

            @Override
            public List<OrdDtos.DictionaryOksmItem> searchOksm(String q) {
                return List.of();
            }

            @Override
            public OrdDtos.VatBreakdown calculateVat(OrdDtos.OrdVatCalculateRequest request) {
                throw new NotImplementedException("openapi");
            }

            @Override
            public void validateAdMarking(boolean ad, OrdDtos.AdMarking marking) {
                // no-op for openapi profile
            }

            @Override
            public OrdDtos.OrdRegisterCreativeResponse registerCreative(
                    UUID userId, UUID postId, ClientRequestContext ctx) {
                throw new NotImplementedException("openapi");
            }

            @Override
            public OrdDtos.OrdRegisterCreativeResponse updateCreative(
                    UUID userId, UUID postId, ClientRequestContext ctx) {
                throw new NotImplementedException("openapi");
            }

            @Override
            public OrdDtos.OrdCreativeStatus creativeStatus(UUID userId, UUID postId) {
                throw new NotImplementedException("openapi");
            }

            @Override
            public OrdDtos.OrdReportRunResponse runReport(
                    UUID userId, OrdDtos.OrdReportRunRequest request, ClientRequestContext ctx) {
                throw new NotImplementedException("openapi");
            }

            @Override
            public CursorPage.OrdReportRowPage listReports(
                    UUID userId,
                    UUID workspaceId,
                    Integer year,
                    Integer month,
                    String provider,
                    String status,
                    String erid) {
                return new CursorPage.OrdReportRowPage(List.of(), null, false);
            }

            @Override
            public CursorPage.OrdCreativePage listCreatives(
                    UUID userId, UUID workspaceId, String provider, String status) {
                return new CursorPage.OrdCreativePage(List.of(), null, false);
            }

            @Override
            public CursorPage.OrdMarkedPostPage listMarkedPosts(
                    UUID userId,
                    UUID workspaceId,
                    String q,
                    String markingStatus,
                    String autoDeleteStatus,
                    UUID channelId) {
                return new CursorPage.OrdMarkedPostPage(List.of(), null, false);
            }

            @Override
            public OrdDtos.OrdDadataPartyLookupResponse lookupPartyByInn(UUID userId, UUID workspaceId, String inn) {
                return new OrdDtos.OrdDadataPartyLookupResponse(
                        false, false, inn, null, null, null, null, null, "openapi");
            }

            @Override
            public OrdDtos.OrdEridCheckResponse checkErid(
                    UUID userId, OrdDtos.OrdEridCheckRequest request, ClientRequestContext ctx) {
                throw new NotImplementedException("openapi");
            }

            @Override
            public void deleteInvoice(UUID userId, UUID invoiceId, ClientRequestContext ctx) {
                throw new NotImplementedException("openapi");
            }

            @Override
            public OrdDtos.OrdReportsExport exportReports(
                    UUID userId,
                    UUID workspaceId,
                    Integer year,
                    Integer month,
                    String provider,
                    String status,
                    OrdDtos.OrdExportFormat format) {
                throw new NotImplementedException("openapi");
            }

            @Override
            public List<OrdDtos.OrdInnMemory> listInnMemory(UUID userId, UUID workspaceId) {
                return List.of();
            }

            @Override
            public OrdDtos.OrdInnMemory getInnMemory(UUID userId, UUID workspaceId, String inn) {
                return null;
            }

            @Override
            public OrdDtos.OrdInnMemory upsertInnMemory(
                    UUID userId,
                    UUID workspaceId,
                    OrdDtos.UpsertOrdInnMemoryRequest request,
                    ClientRequestContext ctx) {
                throw new NotImplementedException("openapi");
            }

            @Override
            public void rememberInnMemory(UUID workspaceId, OrdDtos.AdMarking marking) {
                // no-op for openapi profile
            }
        };
    }
}
