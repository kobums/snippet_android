package com.gowoobro.snippet.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.gowoobro.snippet.core.di.AppContainer
import com.gowoobro.snippet.core.model.BookSearchDto
import com.gowoobro.snippet.core.model.BookStatus
import com.gowoobro.snippet.core.model.BookType
import com.gowoobro.snippet.core.model.LibraryAddRequest
import com.gowoobro.snippet.core.model.PopularBookDto
import com.gowoobro.snippet.core.model.RecordDto
import com.gowoobro.snippet.core.model.ReadingSessionDto
import com.gowoobro.snippet.core.model.UserBookDto
import com.gowoobro.snippet.core.model.UserBookUpdateRequest
import com.gowoobro.snippet.core.network.AppResult
import com.gowoobro.snippet.core.network.getOrDefault
import com.gowoobro.snippet.core.network.getOrNull
import com.gowoobro.snippet.core.network.safeApiCall
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

data class LibraryUiState(
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    // 서재 목록 (전체)
    val allBooks: List<UserBookDto> = emptyList(),
    // 페이지네이션
    val currentPage: Int = 0,
    val isLoadingMore: Boolean = false,
    val hasMore: Boolean = true,
    // 책 검색 화면
    val searchQuery: String = "",
    val searchResults: List<BookSearchDto> = emptyList(),
    val isSearching: Boolean = false,
    val searchPage: Int = 1,
    val hasMoreSearch: Boolean = true,
    val isLoadingMoreSearch: Boolean = false,
    // 인기 도서
    val popularBooks: List<PopularBookDto> = emptyList(),
    val isLoadingPopular: Boolean = false,
    val popularPage: Int = 1,
    val hasMorePopular: Boolean = true,
    val popularFilter: PopularFilter = PopularFilter(),
    // 책 상세 - 책별 기록/세션
    val detailRecords: List<RecordDto> = emptyList(),
    val detailSessions: List<ReadingSessionDto> = emptyList(),
    val isLoadingDetail: Boolean = false,
    // 책 상세 - 현재 보고 있는 책의 최신 상태 (서버 응답 기준).
    // 예전엔 상세 화면이 allBooks(첫 페이지 20권)에서 책을 찾고 없으면 진입 시 스냅샷을 써서,
    // 20권 밖의 책은 상태를 바꿔도 화면에 반영되지 않았다.
    val detailBook: UserBookDto? = null,
    // 책 상세 - 읽은 페이지 저장 중 (저장 버튼 잠금 + 진행 표시)
    val isSavingProgress: Boolean = false,
    // 스낵바 메시지
    val snackbarMessage: String? = null,
)

val LibraryUiState.haveBooks: List<UserBookDto>
    get() = allBooks.filter { it.type == BookType.HAVE }

val LibraryUiState.borrowBooks: List<UserBookDto>
    get() = allBooks.filter { it.type == BookType.BORROW }

val LibraryUiState.wishBooks: List<UserBookDto>
    get() = allBooks.filter { it.type == BookType.WISH }

/**
 * 서재 탭 ViewModel — 보유/대출/위시 목록, 책 검색(알라딘), 인기 도서,
 * 책 추가/상태변경/삭제, 책별 기록·세션 조회(상세용).
 */
class LibraryViewModel(private val container: AppContainer) : ViewModel() {

    private val _uiState = MutableStateFlow(LibraryUiState())
    val uiState: StateFlow<LibraryUiState> = _uiState.asStateFlow()

    private var searchJob: Job? = null

    private val isoFormatter = DateTimeFormatter.ISO_LOCAL_DATE_TIME
    private val dateFormatter = DateTimeFormatter.ISO_LOCAL_DATE

    init {
        loadLibrary()
        // 다른 화면(상세/서재 탭)에서 바뀐 책을 이 ViewModel의 목록에도 반영
        viewModelScope.launch {
            container.userBookChangedEvents.collect { applyBookLocally(it) }
        }
    }

    /** 목록/상세 상태에 서버 응답 책을 반영 (자기 자신이 보낸 이벤트를 다시 받아도 결과는 같다). */
    private fun applyBookLocally(book: UserBookDto) {
        _uiState.update { state ->
            state.copy(
                allBooks = state.allBooks.map { if (it.id == book.id) book else it },
                detailBook = if (state.detailBook?.id == book.id) book else state.detailBook,
            )
        }
    }

    /** PATCH 성공 공통 처리: 로컬 반영 + 다른 화면 전파 + 성공 스낵바. */
    private fun onBookUpdated(book: UserBookDto, message: String?) {
        applyBookLocally(book)
        container.notifyUserBookChanged(book)
        if (message != null) _uiState.update { it.copy(snackbarMessage = message) }
    }

    // ─── 서재 목록 ───────────────────────────────────────────────

    fun loadLibrary() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null, currentPage = 0, hasMore = true) }
            val books = safeApiCall { container.userBookApi.getPaged(0, 20) }
                .getOrDefault(emptyList())
            _uiState.update {
                it.copy(
                    isLoading = false,
                    allBooks = books,
                    currentPage = 0,
                    hasMore = books.size >= 20,
                )
            }
        }
    }

    /**
     * 다음 페이지 로드. [type]을 주면 해당 타입이 최소 1건 확보될 때까지 페이지를 계속 당긴다.
     *
     * API는 타입 무관 페이지를 내려주므로 한 페이지에 요청 탭의 타입이 0건일 수 있다.
     * 그 경우 탭 리스트가 안 자라 스크롤 트리거(snapshotFlow)가 다시 발화하지 않고
     * 무한 스크롤이 조기 종료된다.
     */
    fun loadMoreBooks(type: BookType? = null) {
        val state = _uiState.value
        if (state.isLoadingMore || !state.hasMore) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMore = true) }
            var page = state.currentPage
            while (true) {
                val nextPage = page + 1
                val books = safeApiCall { container.userBookApi.getPaged(nextPage, 20) }
                    .getOrDefault(emptyList())
                page = nextPage
                val hasMore = books.size >= 20
                _uiState.update {
                    it.copy(
                        allBooks = it.allBooks + books,
                        currentPage = nextPage,
                        hasMore = hasMore,
                    )
                }
                if (!hasMore || type == null || books.any { it.type == type }) break
            }
            _uiState.update { it.copy(isLoadingMore = false) }
        }
    }

    fun refresh() = loadLibrary()

    // ─── 책 추가 ──────────────────────────────────────────────────

    fun addBook(
        bookSearch: BookSearchDto,
        type: BookType,
        status: BookStatus,
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
    ) {
        viewModelScope.launch {
            val now = LocalDate.now().format(isoFormatter).let {
                LocalDate.now().atStartOfDay().format(isoFormatter)
            }
            val request = LibraryAddRequest(
                title = bookSearch.title,
                author = bookSearch.author,
                publisher = bookSearch.publisher,
                pubDate = bookSearch.pubDate,
                isbn = bookSearch.isbn,
                coverUrl = bookSearch.coverUrl,
                totalPage = bookSearch.totalPage ?: 0,
                type = type,
                status = status,
                readPage = 0,
                startDate = now,
                endDate = now,
                createDate = now,
            )
            when (val result = safeApiCall { container.userBookApi.add(request) }) {
                is AppResult.Success -> {
                    // POST 응답은 bare Long → 목록 재조회로 동기화
                    loadLibrary()
                    onSuccess()
                }
                is AppResult.Failure -> onError(result.error.message)
            }
        }
    }

    fun addPopularBook(
        book: PopularBookDto,
        type: BookType,
        status: BookStatus,
        onSuccess: () -> Unit,
        onError: (String) -> Unit,
    ) {
        viewModelScope.launch {
            val now = LocalDate.now().atStartOfDay().format(isoFormatter)
            val request = LibraryAddRequest(
                title = book.title,
                author = book.author,
                publisher = book.publisher,
                pubDate = "",
                isbn = book.isbn13,
                coverUrl = book.coverUrl,
                totalPage = 0,
                type = type,
                status = status,
                readPage = 0,
                startDate = now,
                endDate = now,
                createDate = now,
            )
            when (val result = safeApiCall { container.userBookApi.add(request) }) {
                is AppResult.Success -> {
                    loadLibrary()
                    onSuccess()
                }
                is AppResult.Failure -> onError(result.error.message)
            }
        }
    }

    // ─── 책 상태 변경 ─────────────────────────────────────────────

    fun updateBookStatus(id: Long, status: BookStatus, onSuccess: () -> Unit = {}) {
        viewModelScope.launch {
            val result = safeApiCall {
                container.userBookApi.update(id, UserBookUpdateRequest(status = status))
            }
            when (result) {
                is AppResult.Success -> {
                    val message = when (status) {
                        BookStatus.COMPLETED -> "완독 처리했어요"
                        BookStatus.DROPPED -> "중단 처리했어요"
                        BookStatus.READING -> "읽기를 시작했어요"
                        BookStatus.WAITING -> "읽을 예정으로 옮겼어요"
                        BookStatus.NONE -> null
                    }
                    onBookUpdated(result.data, message)
                    onSuccess()
                }
                is AppResult.Failure -> _uiState.update { it.copy(snackbarMessage = result.error.message) }
            }
        }
    }

    fun updateBookType(id: Long, type: BookType) {
        viewModelScope.launch {
            val result = safeApiCall {
                container.userBookApi.update(id, UserBookUpdateRequest(type = type))
            }
            when (result) {
                is AppResult.Success -> {
                    val message = when (type) {
                        BookType.WISH -> "위시리스트로 옮겼어요"
                        BookType.HAVE -> "소장 도서로 바꿨어요"
                        BookType.BORROW -> "대출 중으로 바꿨어요"
                        BookType.RETURN -> "반납 처리했어요"
                    }
                    onBookUpdated(result.data, message)
                }
                is AppResult.Failure -> _uiState.update { it.copy(snackbarMessage = result.error.message) }
            }
        }
    }

    /**
     * 읽은 페이지 직접 수정 (책 상세 진행률 카드 — iOS BookDetailView.commitReadPage와 같은 규칙).
     *
     * 전체 페이지에 도달했고 아직 완독 상태가 아니면 완독으로 바꾸고, 완료일이 비어 있으면 오늘로 채운다.
     * 입력값 범위 검사는 화면에서 끝낸 뒤 호출한다.
     *
     * @param onSuccess 인자는 이번 저장으로 완독 전환됐는지 여부 — 화면이 별점 시트를 띄울 때 쓴다
     * @param onFailure 저장 실패 — 화면이 입력값을 원래대로 되돌린다 (오류 문구는 스낵바로 알린다)
     */
    fun updateBookProgress(
        book: UserBookDto,
        readPage: Int,
        onSuccess: (completed: Boolean) -> Unit = {},
        onFailure: () -> Unit = {},
    ) {
        // 저장 중 연타 방지 — 코루틴이 시작되기 전에 잠가야 두 번째 탭이 막힌다
        if (_uiState.value.isSavingProgress) return
        _uiState.update { it.copy(isSavingProgress = true) }

        val isCompleting = book.totalPage > 0 &&
            readPage == book.totalPage &&
            book.status != BookStatus.COMPLETED
        val request = UserBookUpdateRequest(
            readPage = readPage,
            status = if (isCompleting) BookStatus.COMPLETED else null,
            endDate = if (isCompleting && book.endDate.isBlank()) LocalDate.now().format(dateFormatter) else null,
        )
        viewModelScope.launch {
            val result = try {
                safeApiCall { container.userBookApi.update(book.id, request) }
            } finally {
                _uiState.update { it.copy(isSavingProgress = false) }
            }
            when (result) {
                is AppResult.Success -> {
                    onBookUpdated(
                        result.data,
                        if (isCompleting) "완독 처리했어요" else "${readPage}페이지까지 저장했어요",
                    )
                    onSuccess(isCompleting)
                }
                is AppResult.Failure -> {
                    _uiState.update { it.copy(snackbarMessage = result.error.message) }
                    onFailure()
                }
            }
        }
    }

    /** 반납 예정일 1주 연장. (반납일은 생성/전환 시점에 항상 채워지므로 미설정이면 아무 것도 안 함) */
    fun extendReturnDate(id: Long, currentReturnDate: String?) {
        val base = currentReturnDate
            ?.take(10)
            ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?: return
        viewModelScope.launch {
            val result = safeApiCall {
                container.userBookApi.update(id, UserBookUpdateRequest(returnDate = base.plusDays(7).toString()))
            }
            when (result) {
                is AppResult.Success -> onBookUpdated(result.data, "반납 기한을 1주일 연장했어요")
                is AppResult.Failure -> _uiState.update { it.copy(snackbarMessage = result.error.message) }
            }
        }
    }

    fun updateBookRating(id: Long, rating: Int) {
        viewModelScope.launch {
            val result = safeApiCall {
                container.userBookApi.update(id, UserBookUpdateRequest(rating = rating))
            }
            when (result) {
                is AppResult.Success -> onBookUpdated(result.data, "별점을 저장했어요")
                is AppResult.Failure -> _uiState.update { it.copy(snackbarMessage = result.error.message) }
            }
        }
    }

    fun deleteBook(id: Long, onSuccess: () -> Unit) {
        viewModelScope.launch {
            when (val result = safeApiCall { container.userBookApi.delete(id) }) {
                is AppResult.Success -> {
                    _uiState.update { state ->
                        state.copy(allBooks = state.allBooks.filter { it.id != id })
                    }
                    onSuccess()
                }
                is AppResult.Failure -> _uiState.update { it.copy(snackbarMessage = result.error.message) }
            }
        }
    }

    // ─── 책 검색 ──────────────────────────────────────────────────

    fun setSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query, searchPage = 1, hasMoreSearch = true) }
        searchJob?.cancel()
        if (query.isBlank()) {
            _uiState.update { it.copy(searchResults = emptyList(), isSearching = false) }
            return
        }
        searchJob = viewModelScope.launch {
            delay(500) // 500ms 디바운스
            _uiState.update { it.copy(isSearching = true) }
            val results = safeApiCall { container.bookApi.search(query, 1) }
                .getOrDefault(emptyList())
            _uiState.update {
                it.copy(
                    isSearching = false,
                    searchResults = results,
                    searchPage = 1,
                    hasMoreSearch = results.size >= 10,
                )
            }
        }
    }

    fun loadMoreSearchResults() {
        val state = _uiState.value
        if (state.isLoadingMoreSearch || !state.hasMoreSearch || state.searchQuery.isBlank()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMoreSearch = true) }
            val nextPage = state.searchPage + 1
            val results = safeApiCall { container.bookApi.search(state.searchQuery, nextPage) }
                .getOrDefault(emptyList())
            _uiState.update {
                it.copy(
                    isLoadingMoreSearch = false,
                    searchResults = it.searchResults + results,
                    searchPage = nextPage,
                    hasMoreSearch = results.size >= 10,
                )
            }
        }
    }

    // ─── 인기 도서 ────────────────────────────────────────────────

    private var popularJob: Job? = null

    /** 필터를 바꾸면 처음부터 다시 — 진행 중이던 요청은 취소해 이전 필터 결과가 덮어쓰지 않게 한다. */
    fun setPopularFilter(filter: PopularFilter) {
        if (filter == _uiState.value.popularFilter) return
        _uiState.update { it.copy(popularFilter = filter) }
        loadPopularBooks(reset = true)
    }

    fun loadPopularBooks(reset: Boolean = false) {
        val state = _uiState.value
        if (!reset && (state.isLoadingPopular || !state.hasMorePopular)) return
        if (reset) popularJob?.cancel()
        popularJob = viewModelScope.launch {
            val page = if (reset) 1 else state.popularPage
            _uiState.update {
                if (reset) it.copy(isLoadingPopular = true, popularBooks = emptyList(), popularPage = 1)
                else it.copy(isLoadingPopular = true)
            }
            val filter = _uiState.value.popularFilter
            val end = LocalDate.now()
            val start = end.minusDays(if (filter.monthly) 30 else 7)
            val books = safeApiCall {
                container.bookApi.getPopular(
                    startDt = start.format(DateTimeFormatter.ISO_LOCAL_DATE),
                    endDt = end.format(DateTimeFormatter.ISO_LOCAL_DATE),
                    kdc = filter.kdc,
                    age = filter.age,
                    gender = filter.gender,
                    pageNo = page,
                    pageSize = 20,
                )
            }.getOrDefault(emptyList())
            _uiState.update {
                it.copy(
                    isLoadingPopular = false,
                    popularBooks = if (reset) books else it.popularBooks + books,
                    popularPage = page + 1,
                    hasMorePopular = books.size >= 20,
                )
            }
        }
    }

    // ─── 책 상세 - 기록/세션 ─────────────────────────────────────

    fun loadBookDetail(userBook: UserBookDto) {
        val bookId = userBook.bookId
        val userBookId = userBook.id
        // 진입 즉시 넘겨받은 스냅샷을 보여주고, 서버에서 최신 상태를 받아 교체한다
        // (타이머 세션 종료 등으로 서버값이 바뀌었을 수 있다).
        if (_uiState.value.detailBook?.id != userBookId) {
            _uiState.update { it.copy(detailBook = userBook) }
        }
        viewModelScope.launch {
            safeApiCall { container.userBookApi.getById(userBookId) }.getOrNull()?.let { fresh ->
                applyBookLocally(fresh)
                _uiState.update { it.copy(detailBook = fresh) }
            }
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingDetail = true) }
            val recordsDeferred = viewModelScope.launch {
                val records = safeApiCall { container.recordApi.getByBook(bookId) }
                    .getOrDefault(emptyList())
                _uiState.update { it.copy(detailRecords = records) }
            }
            val sessionsDeferred = viewModelScope.launch {
                val sessions = safeApiCall { container.readingSessionApi.getByBook(userBookId) }
                    .getOrDefault(emptyList())
                _uiState.update { it.copy(detailSessions = sessions) }
            }
            recordsDeferred.join()
            sessionsDeferred.join()
            _uiState.update { it.copy(isLoadingDetail = false) }
        }
    }

    // ─── 스낵바 ───────────────────────────────────────────────────

    fun consumeSnackbar() = _uiState.update { it.copy(snackbarMessage = null) }
    fun consumeError() = _uiState.update { it.copy(errorMessage = null) }

    // ─── Factory ─────────────────────────────────────────────────

    companion object {
        fun factory(container: AppContainer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    LibraryViewModel(container) as T
            }
    }
}

/** 인기 도서 필터 — 서버(YES24 베스트셀러)는 기간 2주 초과면 월간, 아니면 주간 순위를 준다. */
data class PopularFilter(
    val monthly: Boolean = false,
    val kdc: String? = null,
    val age: String? = null,
    val gender: String? = null,
)
