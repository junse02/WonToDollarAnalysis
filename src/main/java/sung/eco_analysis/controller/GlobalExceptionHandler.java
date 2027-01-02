package sung.eco_analysis.controller;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * 화면(View) 컨트롤러에서 처리되지 않은 예외를 친절한 에러 페이지로 렌더링.
 * 스택트레이스를 사용자에게 노출하지 않는다. (환율 메인 화면 + 국내/미국 종목 화면)
 */
@ControllerAdvice(assignableTypes = {WebController.class, StockWebController.class})
@Slf4j
public class GlobalExceptionHandler {

    // 상태 코드를 지정하지 않으면 에러 페이지가 200 OK로 나가 브라우저·모니터링이 장애를 정상 응답으로 본다.
    @ExceptionHandler(Exception.class)
    @ResponseStatus(HttpStatus.INTERNAL_SERVER_ERROR)
    public String handleException(Exception e, Model model) {
        log.error("페이지 렌더링 중 오류", e);
        model.addAttribute("message", "일시적인 오류가 발생했습니다. 잠시 후 다시 시도해 주세요.");
        return "error";
    }
}
