# Stacked PR의 수동 운영

의존하는 작업을 PR별로 리뷰·검증하려면 일렬 stacked PR로 구성할 수 있다. 선행 PR이 병합된 뒤 후속 PR의 정리는 자동화하지 않고 사람이 수동으로 한다. 2026-09-28에 도입한 자동 정리 workflow([ADR 0012](decisions/0012-stacked-pr-restack.md))는 한 번도 활성화되지 않은 채 [ADR 0028](decisions/0028-organization-merge-queue.md)에 따라 제거했다.

## 구성

- 같은 저장소의 일렬 stack `A → B → C`만 쓴다. 분기형 의존 관계는 만들지 않는다.
- 첫 PR의 base는 `main`, 다음 PR의 base는 직전 PR의 head branch다. branch 출발점과 PR base는 별개이므로 생성할 때 둘 다 지정한다.
- agent는 완료 보고에 각 PR의 head/base와 병합 순서를 적는다. 후속 PR이 자동으로 정리된다고 안내하지 않는다.

## 병합과 후속 PR 정리

1. human이 기반 PR(`main`을 base로 하는 PR)부터 squash merge한다. agent는 PR을 merge하거나 merge queue에 넣지 않는다.
2. 다음 PR의 base를 `main`으로 바꾼다. GitHub 문서("Merging a pull request", 2026-12-02 조회)에 따르면 병합된 PR의 head branch를 삭제하면, 그 branch를 base로 하던 같은 저장소의 열린 PR의 base를 GitHub가 병합된 PR의 base로 바꿔 준다. 이 저장소에서 실제로 확인하지는 않았고, merge queue로 병합한 경우에도 같은지는 모른다. 바뀌지 않았으면 `gh pr edit <번호> --base main`으로 바꾼다. base가 아직 부모 branch인 PR을 병합하면 `main`이 아니라 부모 branch에 병합되므로, 병합 전에 base를 확인한다.
3. 후속 branch에는 squash 전 부모의 원래 commit이 남아 있다. 다음 중 하나로 정리한다.
   - force push 없이 맞추려면 base를 바꾼 뒤 일반 PR처럼 merge 방식으로 갱신한다([Commit and Pull Request](development.md#commit-and-pull-request)의 `gh pr update-branch` 사용법). 후속 PR이 부모가 바꾼 줄을 다시 고쳤다면 충돌한다. 이때는 해결하지 않고 충돌 파일과 원인을 보고한다.
   - 부모의 원래 commit을 이력에서 걷어내려면 `git rebase --onto origin/main <부모의 원래 head SHA> <후속 branch>` 후 `git push --force-with-lease=<후속 branch>:<기존 원격 SHA> origin <후속 branch>`로 갱신한다. history rewrite와 force push이므로 human의 명시 승인을 받은 뒤에만 수행한다([Working tree and branch safety](development.md#working-tree-and-branch-safety)).
4. 갱신 후 CI `validate`를 다시 확인하고, 같은 순서로 다음 PR을 병합한다.

리뷰로 부모 PR을 고치면 후속 branch에 자동으로 전파되지 않는다. 필요하면 위 3의 방법으로 후속 branch를 다시 맞춘다. 원격에서 후속 branch를 갱신한 뒤에는 로컬 branch에 미반영 작업이 있을 수 있으므로, 다음 작업 전에 `git fetch origin`, `git status`, 원격과의 diff를 확인한다.
