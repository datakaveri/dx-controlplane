package org.cdpg.dx.aaa.organization.config;


import java.util.List;
import java.util.Map;
import java.util.Set;

public final class Constants {

  public static final String ORGANIZATION_TABLE="organizations";
  public static final String ORG_ID = "id";
  public static final String ORG_NAME = "name";
  public static final String CREATED_AT = "created_at";
  public static final String UPDATED_AT = "updated_at";

  public static final String ORG_JOIN_REQUEST_TABLE = "organization_join_requests";

  public static final String ORG_JOIN_ID = "id";
  public static final String ORGANIZATION_ID = "organization_id";
  public static final String USER_ID = "user_id";
  public static final String STATUS = "status";
  public static final String REQUESTED_AT = "requested_at";
  public static final String PROCESSED_AT = "processed_at";
  public static final String OFFICIAL_EMAIL = "official_email";
  public static final String ORGANIZATION_HIERARCHY_NODE_TABLE = "organization_hierarchy_nodes";

  // organization_user_departments: one row per (member, department).
  public static final String ORG_USER_DEPARTMENT_ID = "id";
  public static final String NODE_ID = "node_id";
  public static final String REQUESTED_NODE_ID = "requested_node_id";
  public static final String REQUESTED_ROLE = "requested_role";
  public static final String ADDITIONAL_INFO = "additional_info";
  // Generated "<requested_role>:<requested_node_id>" column (V95), filter-only.
  public static final String APPROVAL_SCOPE = "approval_scope";
  public static final String PARENT_ID = "parent_id";
  public static final String PARENT_NODE_ID = "parent_node_id";

  public static final String NODE_NAME = "name";

  public static final String LEVEL = "level";

  public static final String PATH = "path";
  public static final String PROCESSED_BY_USER_ID = "processed_by_user_id";
  public static final String PROCESSED_BY_NODE_ID = "processed_by_node_id";
  public static final String PROCESSED_BY_LEVEL = "processed_by_level";
  public static final String REMARKS = "remarks";

  public static final String ORG_USER_ID="id";
  public static final String ROLE="role";

  //CreateOrganizationRequest
  public static final String ORG_CREATE_ID="id";
  public static final String ORG_CREATE_REQUEST_TABLE = "organization_create_requests";
  public static final String REQUESTED_BY="requested_by";
  public static final String ORG_LOGO="logo_path";
  public static final String ENTITY_TYPE="entity_type";
  public static final String ORG_SECTOR="org_sector";
  public static final String ORG_WEBSITE="website_link";
  public static final String ORG_ADDRESS="address";
  public static final String CERTIFICATE="certificate_path";
  public static final String PANCARD="pancard_path";
  public static final String RELEVANT_DOC="relevant_doc_path";
  public static final String EMP_ID="emp_id";
  public static final String JOB_TITLE="job_title";
  public static final String PHONE_NO="phone_no";
  public static final String USER_NAME = "user_name";
  public static final String MANAGER_EMAIL = "manager_email";
  public static final String ORG_DOCUMENTS = "organisation_documents";
  public static final String PROPOSED_HIERARCHY = "proposed_hierarchy";





  public static final List<String> ALL_ORG_CREATE_REQUEST_FIELDS = List.of(
    ORG_CREATE_ID,
    REQUESTED_BY,
    ORG_NAME,
    ENTITY_TYPE,
    ORG_SECTOR,
    ORG_WEBSITE,
    ORG_ADDRESS,
    CERTIFICATE,
    PANCARD,
    RELEVANT_DOC,
    EMP_ID,
    JOB_TITLE,
    PHONE_NO,
    MANAGER_EMAIL,
    ORG_DOCUMENTS,
    CREATED_AT,
    UPDATED_AT
  );

  public static final List<String> ALL_ORG_FIELDS = List.of(
    ORG_ID,
    ORG_NAME,
    ORG_LOGO,
    ENTITY_TYPE,
    ORG_SECTOR,
    ORG_WEBSITE,
    ORG_ADDRESS,
    CERTIFICATE,
    PANCARD,
    RELEVANT_DOC,
    ORG_DOCUMENTS,
    CREATED_AT,
    UPDATED_AT
  );


  public static final String ORG_USER_TABLE = "organization_users";

  //organization user fields
  public static final Map<String, String> ALLOWED_FILTER_MAP_FOR_ORG = Map.of(
          "orgName", ORG_NAME,
          "entityType", ENTITY_TYPE,
          "orgSector", ORG_SECTOR
  );

  public static final Map<String, String> API_TO_DB_ORG = Map.ofEntries(
    Map.entry("orgName", ORG_NAME),
    Map.entry("orgLogo", ORG_LOGO),
    Map.entry("entityType", ENTITY_TYPE),
    Map.entry("orgSector", ORG_SECTOR),
    Map.entry("websiteLink", ORG_WEBSITE),
    Map.entry("address", ORG_ADDRESS),
    Map.entry("certificatePath", CERTIFICATE),
    Map.entry("pancardPath", PANCARD),
    Map.entry("relevantDocPath", RELEVANT_DOC),
    Map.entry("orgDocuments", ORG_DOCUMENTS),
          Map.entry("createdAt", CREATED_AT),
          Map.entry("updatedAt", UPDATED_AT)
  );

  public static final Map<String, String> ALLOWED_FILTER_MAP_FOR_ORG_JOIN_REQUEST = Map.of(
    "status", STATUS,
    "delegatorId" , "delegatorId"
  );

  public static final Map<String, String> API_TO_DB_ORG_JOIN_REQUEST = Map.ofEntries(
    Map.entry("organizationId", ORGANIZATION_ID),
    Map.entry("userId", USER_ID),
    Map.entry("userName", USER_NAME),
    Map.entry("status", STATUS),
    Map.entry("jobTitle", JOB_TITLE),
    Map.entry("empId", EMP_ID),
    Map.entry("requestedAt", REQUESTED_AT),
    Map.entry("processedAt", PROCESSED_AT),
    Map.entry("delegatorId","delegatorId")
  );

  public static final Map<String, String> ALLOWED_FILTER_MAP_FOR_MEMBERSHIP_REQUESTS = Map.of(
    "status", STATUS,
    "userId", USER_ID,
    "departmentRole", REQUESTED_ROLE
  );

  public static final Map<String, String> API_TO_DB_MEMBERSHIP_REQUESTS = Map.ofEntries(
    Map.entry("userId", USER_ID),
    Map.entry("status", STATUS),
    Map.entry("departmentId", REQUESTED_NODE_ID),
    Map.entry("departmentRole", REQUESTED_ROLE),
    Map.entry("createdAt", CREATED_AT),
    Map.entry("updatedAt", UPDATED_AT)
  );

  public static final Map<String, String> ALLOWED_FILTER_MAP_FOR_ORG_USERS = Map.of(
    "organizationId", ORGANIZATION_ID,
    "userId", USER_ID,
    "role", ROLE,
    "delegatorId" , "delegatorId"
  );

  public static final Map<String, String> API_TO_DB_ORG_USERS = Map.ofEntries(
    Map.entry("organizationId", ORGANIZATION_ID),
    Map.entry("userId", USER_ID),
    Map.entry("userName", USER_NAME),
    Map.entry("jobTitle", JOB_TITLE),
    Map.entry("empId", EMP_ID),
    Map.entry("orgManagerphoneNo", PHONE_NO),
    Map.entry("role", ROLE),
          Map.entry("createdAt", CREATED_AT),
            Map.entry("updatedAt", UPDATED_AT)
  );

  public static final Map<String, String> ALLOWED_FILTER_MAP_FOR_ORG_CREATE_REQUEST = Map.of(
    "orgName", ORG_NAME,
    "entityType", ENTITY_TYPE,
    "orgSector", ORG_SECTOR,
    "status", STATUS,
    "delegatorId","delegatorId");

  public static final Map<String, String> API_TO_DB_ORG_CREATE_REQUEST = Map.ofEntries(
          Map.entry("orgName", ORG_NAME),
          Map.entry("entityType", ENTITY_TYPE),
          Map.entry("orgSector", ORG_SECTOR),
          Map.entry("status", STATUS),
          Map.entry("requestedBy", REQUESTED_BY),
          Map.entry("logoPath", ORG_LOGO),
          Map.entry("websiteLink", ORG_WEBSITE),
          Map.entry("address", ORG_ADDRESS),
          Map.entry("certificatePath", CERTIFICATE),
          Map.entry("pancardPath", PANCARD),
          Map.entry("relevantDocPath", RELEVANT_DOC),
          Map.entry("userName", USER_NAME),
          Map.entry("empId", EMP_ID),
          Map.entry("jobTitle", JOB_TITLE),
          Map.entry("orgManagerphoneNo", PHONE_NO),
          Map.entry("managerEmail", MANAGER_EMAIL),
          Map.entry("orgDocuments", ORG_DOCUMENTS),
          Map.entry("createdAt", CREATED_AT),
          Map.entry("updatedAt", UPDATED_AT));

  public static final Set<String> ALLOWED_SORT_FEILDS_ORG = Set.of("createdAt", "orgName", "entityType", "orgSector");

  // Provider request table name (fixes bug: was pointing to organization_create_requests)
  public static final String PROVIDER_REQUEST_TABLE = "provider_requests";

  // provider_type discriminator column
  public static final String PROVIDER_TYPE          = "provider_type";
  public static final String PROVIDER_TYPE_ORG      = "org";
  public static final String PROVIDER_TYPE_PLATFORM = "platform";

  public static final Map<String, String> ALLOWED_FILTER_MAP_FOR_PROVIDER_ROLE_REQUEST = Map.of(
    "status", STATUS,
    "delegatorId", "delegatorId"
  );

  public static final Map<String, String> API_TO_DB_PROVIDER_ROLE_REQUEST = Map.ofEntries(
            Map.entry("userId", USER_ID),
            Map.entry("orgID", ORGANIZATION_ID),
            Map.entry("status", STATUS),
            Map.entry("createdAt", CREATED_AT),
            Map.entry("updatedAt", UPDATED_AT)
  );

  public static final Set<String> ALLOWED_SORT_FIELDS_PROVIDER_ROLE_REQUEST = Set.of("createdAt", "updatedAt");

  // Platform provider request filter maps (COS Admin view)
  public static final Map<String, String> ALLOWED_FILTER_MAP_FOR_PLATFORM_PROVIDER_REQUEST = Map.of(
    "status", STATUS,
    "userId", USER_ID
  );

  public static final Map<String, String> API_TO_DB_PLATFORM_PROVIDER_REQUEST = Map.ofEntries(
    Map.entry("userId",       USER_ID),
    Map.entry("status",       STATUS),
    Map.entry("providerType", PROVIDER_TYPE),
    Map.entry("createdAt",    CREATED_AT),
    Map.entry("updatedAt",    UPDATED_AT)
  );

  public static final Map<String, String> ALLOWED_FILTER_MAP_FOR_COMPUTE_ROLE = Map.of(
          "userName", USER_NAME,
          "status", STATUS,
          "approvedBy", "approved_by",
          "createdAt", CREATED_AT,
          "updatedAt", UPDATED_AT
  );

  public static final Map<String, String> API_TO_DB_COMPUTE_ROLE_REQUEST = Map.ofEntries(
          Map.entry("userId", USER_ID),
          Map.entry("userName", USER_NAME),
          Map.entry("status", STATUS),
          Map.entry("approvedBy", "approved_by"),
            Map.entry("additionalInfo", "additional_info"),
          Map.entry("createdAt", CREATED_AT),
          Map.entry("updatedAt", UPDATED_AT)
  );

  public static final Set<String> ALLOWED_SORT_FIELDS_COMPUTE_ROLE = Set.of("createdAt", "updatedAt");

  public static final String ORGANIZATION_APPROVAL_TABLE = "organization_approvals";

  public static final String ORG_HIERARCHY_DEFINITION_REQUEST_TABLE =
      "organization_hierarchy_definition_requests";

  public static final String ORG_USER_DEPARTMENT_TABLE = "organization_user_departments";
  public static final String DEPARTMENT_MEMBERSHIP_REQUEST_TABLE = "department_membership_requests";
}
