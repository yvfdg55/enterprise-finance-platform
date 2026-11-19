from __future__ import annotations

import uuid
from datetime import date, datetime
from decimal import Decimal
from typing import Any

from sqlalchemy import Boolean, CheckConstraint, Date, DateTime, ForeignKey, Index, Integer, JSON, Numeric, PrimaryKeyConstraint, String, Text, UniqueConstraint, Uuid, func
from sqlalchemy.orm import Mapped, mapped_column, relationship

from app.database.base import Base


class TimestampMixin:
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), server_default=func.now(), nullable=False)
    updated_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), server_default=func.now(), onupdate=func.now(), nullable=False)


def uuid_column(*, primary_key: bool = False, nullable: bool = False, default: Any = uuid.uuid4) -> Mapped[uuid.UUID]:
    return mapped_column(Uuid(as_uuid=True), primary_key=primary_key, default=default, nullable=nullable)


class Tenant(TimestampMixin, Base):
    __tablename__ = 'tenants'
    __table_args__ = (UniqueConstraint('slug', name='uq_tenants_slug'), Index('ix_tenants_status', 'status'))

    id: Mapped[uuid.UUID] = uuid_column(primary_key=True)
    name: Mapped[str] = mapped_column(String(200), nullable=False)
    slug: Mapped[str] = mapped_column(String(80), nullable=False)
    status: Mapped[str] = mapped_column(String(30), default='active', nullable=False)
    default_currency: Mapped[str] = mapped_column(String(3), default='USD', nullable=False)
    settings: Mapped[dict[str, Any]] = mapped_column(JSON, default=dict, nullable=False)

    users: Mapped[list[User]] = relationship(back_populates='tenant', cascade='all, delete-orphan')
    departments: Mapped[list[Department]] = relationship(back_populates='tenant', cascade='all, delete-orphan')


class Permission(TimestampMixin, Base):
    __tablename__ = 'permissions'
    __table_args__ = (UniqueConstraint('code', name='uq_permissions_code'),)

    id: Mapped[uuid.UUID] = uuid_column(primary_key=True)
    code: Mapped[str] = mapped_column(String(100), nullable=False)
    description: Mapped[str] = mapped_column(String(255), nullable=False)

    roles: Mapped[list[Role]] = relationship(secondary='role_permissions', back_populates='permissions')


class Role(TimestampMixin, Base):
    __tablename__ = 'roles'
    __table_args__ = (UniqueConstraint('tenant_id', 'name', name='uq_roles_tenant_name'), Index('ix_roles_tenant', 'tenant_id'))

    id: Mapped[uuid.UUID] = uuid_column(primary_key=True)
    tenant_id: Mapped[uuid.UUID] = mapped_column(ForeignKey('tenants.id', ondelete='CASCADE'), nullable=False)
    name: Mapped[str] = mapped_column(String(80), nullable=False)
    description: Mapped[str] = mapped_column(String(255), nullable=False, default='')
    is_system: Mapped[bool] = mapped_column(Boolean, default=False, nullable=False)

    permissions: Mapped[list[Permission]] = relationship(secondary='role_permissions', back_populates='roles')
    users: Mapped[list[User]] = relationship(back_populates='role')


class RolePermission(TimestampMixin, Base):
    __tablename__ = 'role_permissions'
    __table_args__ = (PrimaryKeyConstraint('role_id', 'permission_id', name='pk_role_permissions'),)
    role_id: Mapped[uuid.UUID] = mapped_column(ForeignKey('roles.id', ondelete='CASCADE'), nullable=False)
    permission_id: Mapped[uuid.UUID] = mapped_column(ForeignKey('permissions.id', ondelete='CASCADE'), nullable=False)


class User(TimestampMixin, Base):
    __tablename__ = 'users'
    __table_args__ = (UniqueConstraint('tenant_id', 'email', name='uq_users_tenant_email'), Index('ix_users_tenant_status', 'tenant_id', 'status'))

    id: Mapped[uuid.UUID] = uuid_column(primary_key=True)
    tenant_id: Mapped[uuid.UUID] = mapped_column(ForeignKey('tenants.id', ondelete='CASCADE'), nullable=False)
    role_id: Mapped[uuid.UUID | None] = mapped_column(ForeignKey('roles.id', ondelete='SET NULL'), nullable=True)
    external_subject: Mapped[str | None] = mapped_column(String(255), nullable=True)
    email: Mapped[str] = mapped_column(String(320), nullable=False)
    display_name: Mapped[str] = mapped_column(String(200), nullable=False)
    status: Mapped[str] = mapped_column(String(30), default='active', nullable=False)
    locale: Mapped[str] = mapped_column(String(5), default='en', nullable=False)

    tenant: Mapped[Tenant] = relationship(back_populates='users')
    role: Mapped[Role | None] = relationship(back_populates='users')
    department_memberships: Mapped[list[UserDepartmentMembership]] = relationship(back_populates='user', cascade='all, delete-orphan')
    documents: Mapped[list[Document]] = relationship(back_populates='owner')


class Department(TimestampMixin, Base):
    __tablename__ = 'departments'
    __table_args__ = (UniqueConstraint('tenant_id', 'code', name='uq_departments_tenant_code'), Index('ix_departments_tenant', 'tenant_id'))

    id: Mapped[uuid.UUID] = uuid_column(primary_key=True)
    tenant_id: Mapped[uuid.UUID] = mapped_column(ForeignKey('tenants.id', ondelete='CASCADE'), nullable=False)
    name: Mapped[str] = mapped_column(String(150), nullable=False)
    code: Mapped[str] = mapped_column(String(40), nullable=False)

    tenant: Mapped[Tenant] = relationship(back_populates='departments')
    memberships: Mapped[list[UserDepartmentMembership]] = relationship(back_populates='department', cascade='all, delete-orphan')


class UserDepartmentMembership(TimestampMixin, Base):
    __tablename__ = 'user_department_memberships'
    __table_args__ = (UniqueConstraint('user_id', 'department_id', name='uq_user_department'), Index('ix_udm_tenant_department', 'tenant_id', 'department_id'))

    id: Mapped[uuid.UUID] = uuid_column(primary_key=True)
    tenant_id: Mapped[uuid.UUID] = mapped_column(ForeignKey('tenants.id', ondelete='CASCADE'), nullable=False)
    user_id: Mapped[uuid.UUID] = mapped_column(ForeignKey('users.id', ondelete='CASCADE'), nullable=False)
    department_id: Mapped[uuid.UUID] = mapped_column(ForeignKey('departments.id', ondelete='CASCADE'), nullable=False)
    is_primary: Mapped[bool] = mapped_column(Boolean, default=False, nullable=False)

    user: Mapped[User] = relationship(back_populates='department_memberships')
    department: Mapped[Department] = relationship(back_populates='memberships')


class Document(TimestampMixin, Base):
    __tablename__ = 'documents'
    __table_args__ = (Index('ix_documents_tenant_status', 'tenant_id', 'status'), Index('ix_documents_tenant_owner', 'tenant_id', 'owner_id'))

    id: Mapped[uuid.UUID] = uuid_column(primary_key=True)
    tenant_id: Mapped[uuid.UUID] = mapped_column(ForeignKey('tenants.id', ondelete='CASCADE'), nullable=False)
    owner_id: Mapped[uuid.UUID | None] = mapped_column(ForeignKey('users.id', ondelete='SET NULL'), nullable=True)
    title: Mapped[str] = mapped_column(String(500), nullable=False)
    document_type: Mapped[str] = mapped_column(String(50), nullable=False)
    status: Mapped[str] = mapped_column(String(30), default='pending', nullable=False)
    classification: Mapped[str] = mapped_column(String(50), default='internal', nullable=False)
    detected_language: Mapped[str | None] = mapped_column(String(20), nullable=True)
    document_metadata: Mapped[dict[str, Any]] = mapped_column('metadata', JSON, default=dict, nullable=False)
    retention_until: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)

    owner: Mapped[User | None] = relationship(back_populates='documents')
    versions: Mapped[list[DocumentVersion]] = relationship(back_populates='document', cascade='all, delete-orphan')


class DocumentVersion(TimestampMixin, Base):
    __tablename__ = 'document_versions'
    __table_args__ = (UniqueConstraint('document_id', 'version_number', name='uq_document_version_number'), Index('ix_document_versions_tenant_status', 'tenant_id', 'status'))

    id: Mapped[uuid.UUID] = uuid_column(primary_key=True)
    tenant_id: Mapped[uuid.UUID] = mapped_column(ForeignKey('tenants.id', ondelete='CASCADE'), nullable=False)
    document_id: Mapped[uuid.UUID] = mapped_column(ForeignKey('documents.id', ondelete='CASCADE'), nullable=False)
    version_number: Mapped[int] = mapped_column(Integer, nullable=False)
    object_uri: Mapped[str] = mapped_column(String(1000), nullable=False)
    checksum_sha256: Mapped[str] = mapped_column(String(64), nullable=False)
    parser_version: Mapped[str | None] = mapped_column(String(50), nullable=True)
    status: Mapped[str] = mapped_column(String(30), default='uploaded', nullable=False)
    size_bytes: Mapped[int] = mapped_column(Integer, default=0, nullable=False)

    document: Mapped[Document] = relationship(back_populates='versions')
    processing_jobs: Mapped[list[DocumentProcessingJob]] = relationship(back_populates='document_version', cascade='all, delete-orphan')
    elements: Mapped[list[DocumentElement]] = relationship(back_populates='document_version', cascade='all, delete-orphan')


class DocumentElement(TimestampMixin, Base):
    __tablename__ = 'document_elements'
    __table_args__ = (
        Index('ix_document_elements_tenant_version', 'tenant_id', 'document_version_id'),
        Index('ix_document_elements_provenance', 'document_version_id', 'page_number', 'sheet_name'),
    )

    id: Mapped[uuid.UUID] = uuid_column(primary_key=True)
    tenant_id: Mapped[uuid.UUID] = mapped_column(ForeignKey('tenants.id', ondelete='CASCADE'), nullable=False)
    document_version_id: Mapped[uuid.UUID] = mapped_column(ForeignKey('document_versions.id', ondelete='CASCADE'), nullable=False)
    element_index: Mapped[int] = mapped_column(Integer, nullable=False)
    element_type: Mapped[str] = mapped_column(String(40), nullable=False)
    content: Mapped[str] = mapped_column(Text, nullable=False)
    page_number: Mapped[int | None] = mapped_column(Integer, nullable=True)
    sheet_name: Mapped[str | None] = mapped_column(String(255), nullable=True)
    row_number: Mapped[int | None] = mapped_column(Integer, nullable=True)
    column_name: Mapped[str | None] = mapped_column(String(100), nullable=True)
    provenance: Mapped[dict[str, Any]] = mapped_column(JSON, default=dict, nullable=False)

    document_version: Mapped[DocumentVersion] = relationship(back_populates='elements')
    embeddings: Mapped[list[DocumentEmbedding]] = relationship(back_populates='document_element', cascade='all, delete-orphan')


class DocumentEmbedding(TimestampMixin, Base):
    __tablename__ = 'document_embeddings'
    __table_args__ = (
        UniqueConstraint('tenant_id', 'document_element_id', 'embedding_version', name='uq_embedding_element_version'),
        Index('ix_embeddings_tenant_version', 'tenant_id', 'embedding_version'),
        Index('ix_embeddings_qdrant_point', 'qdrant_point_id'),
    )

    id: Mapped[uuid.UUID] = uuid_column(primary_key=True)
    tenant_id: Mapped[uuid.UUID] = mapped_column(ForeignKey('tenants.id', ondelete='CASCADE'), nullable=False)
    document_element_id: Mapped[uuid.UUID] = mapped_column(ForeignKey('document_elements.id', ondelete='CASCADE'), nullable=False)
    embedding_model: Mapped[str] = mapped_column(String(255), nullable=False)
    embedding_revision: Mapped[str | None] = mapped_column(String(255), nullable=True)
    embedding_version: Mapped[str] = mapped_column(String(100), nullable=False)
    dimension: Mapped[int] = mapped_column(Integer, nullable=False)
    normalized: Mapped[bool] = mapped_column(Boolean, nullable=False)
    qdrant_point_id: Mapped[str] = mapped_column(String(100), nullable=False)
    status: Mapped[str] = mapped_column(String(30), default='indexed', nullable=False)
    indexed_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)

    document_element: Mapped[DocumentElement] = relationship(back_populates='embeddings')


class DocumentProcessingJob(TimestampMixin, Base):
    __tablename__ = 'document_processing_jobs'
    __table_args__ = (
        UniqueConstraint('tenant_id', 'idempotency_key', name='uq_processing_jobs_tenant_idempotency'),
        Index('ix_processing_jobs_tenant_status', 'tenant_id', 'status'),
        Index('ix_processing_jobs_queue', 'status', 'created_at'),
    )

    id: Mapped[uuid.UUID] = uuid_column(primary_key=True)
    tenant_id: Mapped[uuid.UUID] = mapped_column(ForeignKey('tenants.id', ondelete='CASCADE'), nullable=False)
    document_version_id: Mapped[uuid.UUID] = mapped_column(ForeignKey('document_versions.id', ondelete='CASCADE'), nullable=False)
    stage: Mapped[str] = mapped_column(String(50), nullable=False)
    status: Mapped[str] = mapped_column(String(30), default='queued', nullable=False)
    attempt_count: Mapped[int] = mapped_column(Integer, default=0, nullable=False)
    idempotency_key: Mapped[str] = mapped_column(String(255), nullable=False)
    started_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)
    completed_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)
    next_attempt_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True), nullable=True)
    error_code: Mapped[str | None] = mapped_column(String(100), nullable=True)
    error_message: Mapped[str | None] = mapped_column(Text, nullable=True)

    document_version: Mapped[DocumentVersion] = relationship(back_populates='processing_jobs')


class Customer(TimestampMixin, Base):
    __tablename__ = 'customers'
    __table_args__ = (UniqueConstraint('tenant_id', 'external_ref', name='uq_customers_tenant_external_ref'), Index('ix_customers_tenant_status', 'tenant_id', 'status'))

    id: Mapped[uuid.UUID] = uuid_column(primary_key=True)
    tenant_id: Mapped[uuid.UUID] = mapped_column(ForeignKey('tenants.id', ondelete='CASCADE'), nullable=False)
    external_ref: Mapped[str] = mapped_column(String(100), nullable=False)
    legal_name: Mapped[str] = mapped_column(String(250), nullable=False)
    email: Mapped[str | None] = mapped_column(String(320), nullable=True)
    status: Mapped[str] = mapped_column(String(30), default='active', nullable=False)


class Employee(TimestampMixin, Base):
    __tablename__ = 'employees'
    __table_args__ = (UniqueConstraint('tenant_id', 'employee_number', name='uq_employees_tenant_number'), Index('ix_employees_tenant_department', 'tenant_id', 'department_id'))

    id: Mapped[uuid.UUID] = uuid_column(primary_key=True)
    tenant_id: Mapped[uuid.UUID] = mapped_column(ForeignKey('tenants.id', ondelete='CASCADE'), nullable=False)
    department_id: Mapped[uuid.UUID | None] = mapped_column(ForeignKey('departments.id', ondelete='SET NULL'), nullable=True)
    employee_number: Mapped[str] = mapped_column(String(50), nullable=False)
    full_name: Mapped[str] = mapped_column(String(200), nullable=False)
    job_title: Mapped[str] = mapped_column(String(150), nullable=False)
    hired_on: Mapped[date | None] = mapped_column(Date, nullable=True)
    status: Mapped[str] = mapped_column(String(30), default='active', nullable=False)


class Product(TimestampMixin, Base):
    __tablename__ = 'products'
    __table_args__ = (
        UniqueConstraint('tenant_id', 'sku', name='uq_products_tenant_sku'),
        CheckConstraint('unit_price >= 0', name='ck_products_unit_price_non_negative'),
        Index('ix_products_tenant_status', 'tenant_id', 'status'),
    )

    id: Mapped[uuid.UUID] = uuid_column(primary_key=True)
    tenant_id: Mapped[uuid.UUID] = mapped_column(ForeignKey('tenants.id', ondelete='CASCADE'), nullable=False)
    sku: Mapped[str] = mapped_column(String(80), nullable=False)
    name: Mapped[str] = mapped_column(String(250), nullable=False)
    category: Mapped[str | None] = mapped_column(String(100), nullable=True)
    unit_price: Mapped[Decimal] = mapped_column(Numeric(18, 2), nullable=False)
    currency: Mapped[str] = mapped_column(String(3), default='USD', nullable=False)
    status: Mapped[str] = mapped_column(String(30), default='active', nullable=False)


class SalesRecord(TimestampMixin, Base):
    __tablename__ = 'sales_records'
    __table_args__ = (Index('ix_sales_tenant_date', 'tenant_id', 'sold_on'), Index('ix_sales_tenant_customer', 'tenant_id', 'customer_id'), CheckConstraint('quantity > 0', name='ck_sales_quantity_positive'), CheckConstraint('total_amount >= 0', name='ck_sales_total_non_negative'))

    id: Mapped[uuid.UUID] = uuid_column(primary_key=True)
    tenant_id: Mapped[uuid.UUID] = mapped_column(ForeignKey('tenants.id', ondelete='CASCADE'), nullable=False)
    customer_id: Mapped[uuid.UUID | None] = mapped_column(ForeignKey('customers.id', ondelete='SET NULL'), nullable=True)
    product_id: Mapped[uuid.UUID | None] = mapped_column(ForeignKey('products.id', ondelete='SET NULL'), nullable=True)
    invoice_number: Mapped[str] = mapped_column(String(100), nullable=False)
    sold_on: Mapped[date] = mapped_column(Date, nullable=False)
    quantity: Mapped[Decimal] = mapped_column(Numeric(18, 3), nullable=False)
    unit_price: Mapped[Decimal] = mapped_column(Numeric(18, 2), nullable=False)
    total_amount: Mapped[Decimal] = mapped_column(Numeric(18, 2), nullable=False)
    currency: Mapped[str] = mapped_column(String(3), default='USD', nullable=False)
    status: Mapped[str] = mapped_column(String(30), default='posted', nullable=False)


class FinancialTransaction(TimestampMixin, Base):
    __tablename__ = 'financial_transactions'
    __table_args__ = (Index('ix_transactions_tenant_occurred', 'tenant_id', 'occurred_at'), Index('ix_transactions_tenant_status', 'tenant_id', 'status'), CheckConstraint('amount <> 0', name='ck_transactions_amount_non_zero'))

    id: Mapped[uuid.UUID] = uuid_column(primary_key=True)
    tenant_id: Mapped[uuid.UUID] = mapped_column(ForeignKey('tenants.id', ondelete='CASCADE'), nullable=False)
    customer_id: Mapped[uuid.UUID | None] = mapped_column(ForeignKey('customers.id', ondelete='SET NULL'), nullable=True)
    employee_id: Mapped[uuid.UUID | None] = mapped_column(ForeignKey('employees.id', ondelete='SET NULL'), nullable=True)
    product_id: Mapped[uuid.UUID | None] = mapped_column(ForeignKey('products.id', ondelete='SET NULL'), nullable=True)
    external_ref: Mapped[str | None] = mapped_column(String(120), nullable=True)
    transaction_type: Mapped[str] = mapped_column(String(50), nullable=False)
    amount: Mapped[Decimal] = mapped_column(Numeric(18, 2), nullable=False)
    currency: Mapped[str] = mapped_column(String(3), nullable=False)
    occurred_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), nullable=False)
    status: Mapped[str] = mapped_column(String(30), default='posted', nullable=False)
    description: Mapped[str | None] = mapped_column(String(500), nullable=True)


class AuditLog(TimestampMixin, Base):
    __tablename__ = 'audit_logs'
    __table_args__ = (Index('ix_audit_logs_tenant_created', 'tenant_id', 'created_at'), Index('ix_audit_logs_tenant_actor', 'tenant_id', 'actor_user_id'))

    id: Mapped[uuid.UUID] = uuid_column(primary_key=True)
    tenant_id: Mapped[uuid.UUID] = mapped_column(ForeignKey('tenants.id', ondelete='CASCADE'), nullable=False)
    actor_user_id: Mapped[uuid.UUID | None] = mapped_column(ForeignKey('users.id', ondelete='SET NULL'), nullable=True)
    action: Mapped[str] = mapped_column(String(100), nullable=False)
    resource_type: Mapped[str] = mapped_column(String(100), nullable=False)
    resource_id: Mapped[uuid.UUID | None] = mapped_column(Uuid(as_uuid=True), nullable=True)
    outcome: Mapped[str] = mapped_column(String(30), nullable=False)
    event_metadata: Mapped[dict[str, Any]] = mapped_column('metadata', JSON, default=dict, nullable=False)
    integrity_hash: Mapped[str | None] = mapped_column(String(128), nullable=True)


class AgentExecution(TimestampMixin, Base):
    __tablename__ = 'agent_executions'
    __table_args__ = (Index('ix_agent_executions_tenant_status', 'tenant_id', 'status'), Index('ix_agent_executions_tenant_created', 'tenant_id', 'created_at'))

    id: Mapped[uuid.UUID] = uuid_column(primary_key=True)
    tenant_id: Mapped[uuid.UUID] = mapped_column(ForeignKey('tenants.id', ondelete='CASCADE'), nullable=False)
    initiated_by: Mapped[uuid.UUID | None] = mapped_column(ForeignKey('users.id', ondelete='SET NULL'), nullable=True)
    model_configuration_id: Mapped[uuid.UUID | None] = mapped_column(ForeignKey('model_configurations.id', ondelete='SET NULL'), nullable=True)
    agent_type: Mapped[str] = mapped_column(String(80), nullable=False)
    status: Mapped[str] = mapped_column(String(30), default='queued', nullable=False)
    input_payload: Mapped[dict[str, Any]] = mapped_column(JSON, default=dict, nullable=False)
    output_payload: Mapped[dict[str, Any] | None] = mapped_column(JSON, nullable=True)
    error_message: Mapped[str | None] = mapped_column(Text, nullable=True)


class ModelConfiguration(TimestampMixin, Base):
    __tablename__ = 'model_configurations'
    __table_args__ = (UniqueConstraint('tenant_id', 'name', name='uq_model_configs_tenant_name'), Index('ix_model_configs_tenant_active', 'tenant_id', 'is_active'))

    id: Mapped[uuid.UUID] = uuid_column(primary_key=True)
    tenant_id: Mapped[uuid.UUID] = mapped_column(ForeignKey('tenants.id', ondelete='CASCADE'), nullable=False)
    name: Mapped[str] = mapped_column(String(100), nullable=False)
    provider: Mapped[str] = mapped_column(String(80), nullable=False)
    model_name: Mapped[str] = mapped_column(String(150), nullable=False)
    configuration: Mapped[dict[str, Any]] = mapped_column(JSON, default=dict, nullable=False)
    is_active: Mapped[bool] = mapped_column(Boolean, default=True, nullable=False)


class SubscriptionPlan(TimestampMixin, Base):
    __tablename__ = 'subscription_plans'
    __table_args__ = (UniqueConstraint('code', name='uq_subscription_plans_code'),)

    id: Mapped[uuid.UUID] = uuid_column(primary_key=True)
    code: Mapped[str] = mapped_column(String(50), nullable=False)
    name: Mapped[str] = mapped_column(String(100), nullable=False)
    monthly_price: Mapped[Decimal] = mapped_column(Numeric(18, 2), nullable=False)
    limits: Mapped[dict[str, Any]] = mapped_column(JSON, default=dict, nullable=False)
    is_active: Mapped[bool] = mapped_column(Boolean, default=True, nullable=False)


class UsageRecord(TimestampMixin, Base):
    __tablename__ = 'usage_records'
    __table_args__ = (Index('ix_usage_tenant_period', 'tenant_id', 'period_start'), Index('ix_usage_tenant_type', 'tenant_id', 'usage_type'), CheckConstraint('quantity >= 0', name='ck_usage_quantity_non_negative'), CheckConstraint('period_end >= period_start', name='ck_usage_period_order'))

    id: Mapped[uuid.UUID] = uuid_column(primary_key=True)
    tenant_id: Mapped[uuid.UUID] = mapped_column(ForeignKey('tenants.id', ondelete='CASCADE'), nullable=False)
    subscription_plan_id: Mapped[uuid.UUID | None] = mapped_column(ForeignKey('subscription_plans.id', ondelete='SET NULL'), nullable=True)
    usage_type: Mapped[str] = mapped_column(String(80), nullable=False)
    quantity: Mapped[Decimal] = mapped_column(Numeric(18, 4), nullable=False)
    unit: Mapped[str] = mapped_column(String(30), nullable=False)
    period_start: Mapped[date] = mapped_column(Date, nullable=False)
    period_end: Mapped[date] = mapped_column(Date, nullable=False)
    usage_metadata: Mapped[dict[str, Any]] = mapped_column('metadata', JSON, default=dict, nullable=False)
