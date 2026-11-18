from sqlalchemy.orm import DeclarativeBase


class Base(DeclarativeBase):
    """Declarative base for the EnterpriseMind relational model."""


metadata = Base.metadata
