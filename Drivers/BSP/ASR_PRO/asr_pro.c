#include "asr_pro.h"    
#include "system.h"
#include "string.h"
#include "stdio.h"
#include "lcd_menu.h"

#define ASR_PRO_REC_HEAD 0x55
#define ASR_PRO_REC_END 0xff

static uint8_t asr_pro_rx_buf[3];
static uint8_t asr_pro_rx_len = 0;
static uint8_t asr_pro_rx_flag = 0;

void ASR_PRO_Init(uint32_t sclk, uint32_t baudrate)
{
    RCC->APB1ENR |= RCC_APB1ENR_USART3EN;
    RCC->APB2ENR |= RCC_APB2ENR_IOPBEN;

    sys_gpio_set(ASR_PRO_UART_TX_PORT, ASR_PRO_UART_TX_PIN,SYS_GPIO_MODE_AF, SYS_GPIO_OTYPE_PP, SYS_GPIO_SPEED_HIGH, SYS_GPIO_PUPD_PU);   /* 串口TX脚 模式设置 */
    sys_gpio_set(ASR_PRO_UART_RX_PORT, ASR_PRO_UART_RX_PIN,SYS_GPIO_MODE_IN, SYS_GPIO_OTYPE_PP, SYS_GPIO_SPEED_HIGH, SYS_GPIO_PUPD_PU);   /* 串口RX脚 必须设置成输入模式 */

    uint32_t temp = (sclk * 1000000 + baudrate / 2) / baudrate;  /* 得到BRR, 采用四舍五入计算 */
    ASR_PRO_UART->BRR = temp;//设置波特率
    ASR_PRO_UART->CR1 &= ~USART_CR1_PCE_Msk;//无校验
    ASR_PRO_UART->CR1 &= ~USART_CR1_M_Msk;//8数据 1停止
    ASR_PRO_UART->CR1 |= USART_CR1_TE;//发送使能
    ASR_PRO_UART->CR2 &= ~USART_CR2_STOP_Msk;
    //ESP01S_UART->CR1 |= USART_CR1_IDLEIE;

    /* 使能接收中断 */
    ASR_PRO_UART->CR1 |= USART_CR1_RE;
    ASR_PRO_UART->CR1 |= 1 << 5;    /* RXNEIE = 1, 接收缓冲区非空中断使能 */
    
    sys_nvic_init(6, 0, ASR_PRO_UART_IRQ, 4); /* 组2，最低优先级 */


	ASR_PRO_UART->CR1 |= USART_CR1_UE;//串口使能   
}
uint8_t a = 0;


void ASR_PRO_UART_IRQHANDLER(void)
{
    uint8_t rec_data;
    if (USART3->SR & USART_SR_RXNE) {
        rec_data = USART3->DR;
        if (rec_data == ASR_PRO_REC_HEAD)
        {
            memset(asr_pro_rx_buf,0,sizeof(asr_pro_rx_buf));
            asr_pro_rx_len = 0;
            asr_pro_rx_flag = 1;
        }
        else if (asr_pro_rx_flag == 1)
        {
            asr_pro_rx_buf[asr_pro_rx_len++] = rec_data;            
        }
        if(rec_data == ASR_PRO_REC_END)
        {
            switch (asr_pro_rx_buf[0])
            {
			case 0x01:
				a = 1;
                break;
            case 0x02:
				a = 2;
			 break;
            case 0x03:
                a = 3;
                break;
            case 0x04:
         
                break;
                break;
            case 0x05:
                break;
            case 0x06:
                break;
            case 0x07:
               
                break;
            case 0x08:
            
                break;
            case 0x09:
               
                break;
            case 0x10:
              
                break;
            default:
                break;
            }
            asr_pro_rx_flag = 0;
        }
        
    }
}