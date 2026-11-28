from interaction.tasks import (Task as BaseTask, TaskClient as BaseClient, PublicClarification,
                               parse_task as base_parse_task, Draft)
from pydantic import model_validator
from .schemas import AgentResult


class PublicResult(AgentResult):
    clarification: PublicClarification | None = None

    @model_validator(mode="before")
    @classmethod
    def ignore_advisory_evidence(cls, value):
        # Historical card evidence is presentation data; current reads reverify it.
        if isinstance(value, dict):
            value = {key: item for key, item in value.items()
                     if key not in {"v15_advice", "household_overview", "overview_focus"}}
        return value


class Task(BaseTask):
    result: PublicResult | None


class TaskClient(BaseClient):
    task_type = Task


def parse_task(value, household_id):
    return base_parse_task(value, household_id, task_type=Task)
